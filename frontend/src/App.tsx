import Brand from './ui/Brand';
import { lazy, Suspense, useEffect } from 'react';
import { BrowserRouter, Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { AuthProvider, useAuth } from './AuthContext';
import AuthPage, { safeReturnPath } from './AuthPage';
import LandingPage from './LandingPage';

const Workspace = lazy(() => import('./Workspace'));

function SessionLoading() {
  return <main className="session-loading ui-root" role="status"><Brand/><span className="session-spinner" aria-hidden="true"/><p>Opening your workspace…</p></main>;
}

function titleFor(pathname: string, authenticated: boolean): string {
  if (!authenticated) {
    if (pathname === '/login') return 'Sign in · DocuMind AI';
    if (pathname === '/register') return 'Create account · DocuMind AI';
    return 'DocuMind AI — Private document intelligence';
  }
  if (pathname.startsWith('/collections/')) return 'Collection · DocuMind AI';
  if (pathname.startsWith('/chats')) return 'Conversations · DocuMind AI';
  switch (pathname) {
    case '/collections': return 'Collections · DocuMind AI';
    case '/documents': return 'All documents · DocuMind AI';
    case '/settings': return 'Settings · DocuMind AI';
    default: return 'Dashboard · DocuMind AI';
  }
}

function Pages() {
  const { user, loading } = useAuth();
  const location = useLocation();
  useEffect(() => { document.title = titleFor(location.pathname, Boolean(user)); }, [location.pathname, user]);
  if (loading) return <SessionLoading/>;
  if (!user) return <Routes>
    <Route path="/" element={<LandingPage/>}/>
    <Route path="/login" element={<AuthPage mode="login"/>}/>
    <Route path="/register" element={<AuthPage mode="register"/>}/>
    <Route path="*" element={<Navigate to="/login" replace state={{ from: location.pathname + location.search }}/>}/>
  </Routes>;
  return <Suspense fallback={<SessionLoading/>}><Routes>
    <Route path="/login" element={<Navigate to={safeReturnPath(location.state?.from)} replace/>}/>
    <Route path="/register" element={<Navigate to={safeReturnPath(location.state?.from)} replace/>}/>
    <Route path="/" element={<Workspace/>}/>
    <Route path="/collections" element={<Workspace/>}/>
    <Route path="/collections/:id" element={<Workspace/>}/>
    <Route path="/documents" element={<Workspace/>}/>
    <Route path="/chats" element={<Workspace/>}/>
    <Route path="/chats/:chatId" element={<Workspace/>}/>
    <Route path="/settings" element={<Workspace/>}/>
    <Route path="*" element={<Navigate to="/" replace/>}/>
  </Routes></Suspense>;
}
export default function App() { return <BrowserRouter><AuthProvider><Pages/></AuthProvider></BrowserRouter>; }
