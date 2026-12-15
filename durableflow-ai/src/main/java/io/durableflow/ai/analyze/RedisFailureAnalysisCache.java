package io.durableflow.ai.analyze;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Redis-backed {@link FailureAnalysisCache} with automatic fallback to {@link InMemoryFailureAnalysisCache}.
 */
public final class RedisFailureAnalysisCache implements FailureAnalysisCache {

    private static final Logger log = LoggerFactory.getLogger(RedisFailureAnalysisCache.class);

    private final String host;
    private final int port;
    private final ObjectMapper objectMapper;
    private final InMemoryFailureAnalysisCache fallback = new InMemoryFailureAnalysisCache();

    public RedisFailureAnalysisCache(String host, int port, ObjectMapper objectMapper) {
        this.host = host == null ? "" : host.trim();
        this.port = port;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<FailureAnalysisResult> get(String cacheKey) {
        if (host.isEmpty()) {
            return fallback.get(cacheKey);
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 500);
            socket.setSoTimeout(500);
            OutputStream out = socket.getOutputStream();
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            sendCommand(out, "GET", "df:ai:fa:" + cacheKey);
            String header = in.readLine();
            if (header == null || header.equals("$-1") || !header.startsWith("$")) {
                return Optional.empty();
            }
            int len = Integer.parseInt(header.substring(1));
            char[] buf = new char[len];
            int read = 0;
            while (read < len) {
                int r = in.read(buf, read, len - read);
                if (r < 0) {
                    break;
                }
                read += r;
            }
            String json = new String(buf, 0, read);
            return Optional.of(objectMapper.readValue(json, FailureAnalysisResult.class));
        } catch (Exception e) {
            log.debug("Redis cache get failed ({}), falling back to memory", e.getMessage());
            return fallback.get(cacheKey);
        }
    }

    @Override
    public void put(String cacheKey, FailureAnalysisResult result) {
        fallback.put(cacheKey, result);
        if (host.isEmpty()) {
            return;
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 500);
            socket.setSoTimeout(500);
            OutputStream out = socket.getOutputStream();
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            String json = objectMapper.writeValueAsString(result);
            sendCommand(out, "SET", "df:ai:fa:" + cacheKey, json, "EX", "3600");
            in.readLine();
        } catch (Exception e) {
            log.debug("Redis cache put failed ({}), cached in memory only", e.getMessage());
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
