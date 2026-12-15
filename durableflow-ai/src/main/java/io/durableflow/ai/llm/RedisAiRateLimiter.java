package io.durableflow.ai.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * Redis-backed fixed-minute {@link AiRateLimiter} with automatic fallback to {@link InMemoryAiRateLimiter}.
 */
public final class RedisAiRateLimiter implements AiRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisAiRateLimiter.class);

    private final String host;
    private final int port;
    private final int maxPerMinute;
    private final InMemoryAiRateLimiter fallback;

    public RedisAiRateLimiter(String host, int port, int maxPerMinute) {
        this.host = host == null ? "" : host.trim();
        this.port = port;
        this.maxPerMinute = maxPerMinute;
        this.fallback = new InMemoryAiRateLimiter(maxPerMinute);
    }

    @Override
    public void acquire(String key) {
        if (host.isEmpty()) {
            fallback.acquire(key);
            return;
        }

        String bucketKey = "df:ai:rl:" + ((key == null || key.isBlank()) ? "default" : key)
                + ":" + (Instant.now().getEpochSecond() / 60L);
        try {
            long count = incrementWithExpiry(bucketKey);
            if (count > maxPerMinute) {
                throw new LlmException(429, "AI rate limit exceeded (Redis)", true, null);
            }
        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            log.debug("Redis rate limiter unavailable ({}), falling back to in-memory limiter", e.getMessage());
            fallback.acquire(key);
        }
    }

    private long incrementWithExpiry(String key) throws Exception {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 500);
            socket.setSoTimeout(500);
            OutputStream out = socket.getOutputStream();
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

            sendCommand(out, "INCR", key);
            String incrResp = in.readLine();
            if (incrResp == null || !incrResp.startsWith(":")) {
                throw new IllegalStateException("Unexpected Redis INCR response: " + incrResp);
            }
            long count = Long.parseLong(incrResp.substring(1));
            if (count == 1L) {
                sendCommand(out, "EXPIRE", key, "65");
                in.readLine();
            }
            return count;
        }
    }

    private static void sendCommand(OutputStream out, String... args) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append('*').append(args.length).append("\r\n");
        for (String arg : args) {
            byte[] bytes = arg.getBytes(StandardCharsets.UTF_8);
            sb.append('$').append(bytes.length).append("\r\n");
            sb.append(arg).append("\r\n");
        }
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
