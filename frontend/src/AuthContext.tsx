import Brand from './ui/Brand';
import { Button } from './ui/Button';
import { createContext, useContext, useEffect, useState, type ReactNode } from 'react';
import { useLocation } from 'react-router-dom';
import { currentUser, initializeSession, type Profile } from './api';
const AuthContext = createContext<{ user: Profile | null; loading: boolean }>({ user: null, loading: true });
const PUBLIC_PATHS = ['/', '/login', '/register'];
export function AuthProvider({ children }: { children: ReactNode }) {
  const location = useLocation();
  const [user, setUser] = useState(currentUser);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  useEffect(() => {
    const changed = () => { const current = currentUser(); setUser(current); if (current) setError(''); };
    window.addEventListener('sessionchange', changed);
    initializeSession().catch(() => setError('Unable to reach the server. Check your connection and reload.')).finally(() => setLoading(false));
    return () => window.removeEventListener('sessionchange', changed);
  }, []);
  // A failed session bootstrap must never hide the public landing/auth pages
  // (for example while a sleeping free-tier backend is still waking up).
  if (error && !user && !PUBLIC_PATHS.includes(location.pathname)) return <main className="auth-page ui-root"><div className="auth-card"><Brand/><h1>Connection unavailable</h1><p role="alert">{error}</p><Button variant="primary" size="md" onClick={() => window.location.reload()}>Try again</Button></div></main>;
  return <AuthContext.Provider value={{ user, loading }}>{children}</AuthContext.Provider>;
}
export const useAuth = () => useContext(AuthContext);
