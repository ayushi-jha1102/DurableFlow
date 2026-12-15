import React, { createContext, useCallback, useContext, useEffect, useState } from 'react';
import { apiFetch, setAuthToken, setUnauthorizedHandler } from '../api/client';
import type { LoginResponse, Role } from '../api/types';

const STORAGE_KEY = 'durableflow_auth';

export interface AuthSession {
  accessToken: string;
  username: string;
  role: Role;
  namespace: string;
}

interface AuthContextValue {
  session: AuthSession | null;
  login: (username: string, password: string) => Promise<void>;
  logout: () => void;
  canOperate: boolean;
  isAdmin: boolean;
}

const AuthContext = createContext<AuthContextValue | null>(null);

function loadStoredSession(): AuthSession | null {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as AuthSession;
    if (parsed.accessToken) {
      setAuthToken(parsed.accessToken);
      return parsed;
    }
  } catch {
    // Ignore invalid storage
  }
  return null;
}

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const [session, setSession] = useState<AuthSession | null>(() => loadStoredSession());

  const logout = useCallback(() => {
    setAuthToken(null);
    sessionStorage.removeItem(STORAGE_KEY);
    setSession(null);
  }, []);

  useEffect(() => {
    setUnauthorizedHandler(logout);
  }, [logout]);

  const login = useCallback(async (username: string, password: string) => {
    const res = await apiFetch<LoginResponse>('/v1/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    });
    const next: AuthSession = {
      accessToken: res.accessToken,
      username: res.username,
      role: res.role,
      namespace: res.namespace,
    };
    setAuthToken(next.accessToken);
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify(next));
    setSession(next);
  }, []);

  const canOperate = session?.role === 'OPERATOR' || session?.role === 'ADMIN';
  const isAdmin = session?.role === 'ADMIN';

  return (
    <AuthContext.Provider value={{ session, login, logout, canOperate, isAdmin }}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used inside AuthProvider');
  }
  return ctx;
}
