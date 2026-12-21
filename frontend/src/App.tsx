import Brand from './ui/Brand';
import { BrowserRouter, Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { AuthProvider, useAuth } from './AuthContext';
import AuthPage, { safeReturnPath } from './AuthPage';
import Workspace from './Workspace';
function Pages() {
  const { user, loading } = useAuth();
  const location = useLocation();
  if (loading) return <main className="session-loading ui-root" role="status"><Brand/><span className="session-spinner" aria-hidden="true"/><p>Opening your workspace…</p></main>;
  if (!user) return <Routes><Route path="/login" element={<AuthPage mode="login"/>}/><Route path="/register" element={<AuthPage mode="register"/>}/><Route path="*" element={<Navigate to="/login" replace state={{ from: location.pathname + location.search }}/>} /></Routes>;
  return <Routes><Route path="/login" element={<Navigate to={safeReturnPath(location.state?.from)} replace/>}/><Route path="/register" element={<Navigate to={safeReturnPath(location.state?.from)} replace/>}/><Route path="/" element={<Workspace/>}/><Route path="/collections" element={<Workspace/>}/><Route path="/collections/:id" element={<Workspace/>}/><Route path="/chats" element={<Workspace/>}/><Route path="/chats/:chatId" element={<Workspace/>}/><Route path="/settings" element={<Workspace/>}/><Route path="*" element={<Navigate to="/" replace/>}/></Routes>;
}
export default function App() { return <BrowserRouter><AuthProvider><Pages/></AuthProvider></BrowserRouter>; }
