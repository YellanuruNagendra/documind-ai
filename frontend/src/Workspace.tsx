import Brand from './ui/Brand';
import { Button, LinkButton } from './ui/Button';
import { useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from './AuthContext';
import { logout } from './api';
import CollectionsPanel from './CollectionsPanel';
import ProfilePage from './ProfilePage';
import ChatsPanel from './ChatsPanel';
import Dashboard from './Dashboard';
import AllDocumentsPage from './AllDocumentsPage';
import { ArrowRight, ArrowUpRight, BookOpen, ChevronRight, Database, FileCheck2, FileText, Folder, LayoutDashboard, LockKeyhole, MessageSquare, RefreshCw, Search, Settings, ShieldCheck, Sparkles , House, LogOut, Rocket, Menu, ChevronDown } from './ui/icons';

type Health = 'checking' | 'connected' | 'unavailable';

export default function Workspace() {
  const { user } = useAuth(); const location = useLocation(); const navigate = useNavigate();
  const [logoutError,setLogoutError] = useState(''); const [loggingOut,setLoggingOut] = useState(false);
  const settings = location.pathname === '/settings'; const chats = location.pathname.startsWith('/chats');
  const allDocuments = location.pathname === '/documents';
  const overview = location.pathname === '/'; const collectionDetail = /^\/collections\/[^/]+$/.test(location.pathname);
  async function signOut() { setLoggingOut(true);setLogoutError('');try { await logout(); navigate('/login'); } catch { setLogoutError('Sign out failed. Please try again.'); } finally {setLoggingOut(false);} }
  const profileRef = useRef<HTMLDetailsElement>(null); const mobileRef = useRef<HTMLDetailsElement>(null);
  const closeProfile = () => { if (profileRef.current) profileRef.current.open = false; };
  const closeMobile = () => { if (mobileRef.current) mobileRef.current.open = false; };
  useEffect(() => { closeProfile(); closeMobile(); }, [location.pathname, location.search, location.key]);
  useEffect(() => {
    const onPointerDown = (event: PointerEvent) => {
      const target = event.target as Node;
      for (const ref of [profileRef, mobileRef]) {
        const details = ref.current;
        if (details?.open && !details.contains(target)) details.open = false;
      }
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return;
      for (const ref of [profileRef, mobileRef]) {
        if (ref.current?.open) { ref.current.open = false; ref.current.querySelector('summary')?.focus(); }
      }
    };
    document.addEventListener('pointerdown', onPointerDown); document.addEventListener('keydown', onKeyDown);
    return () => { document.removeEventListener('pointerdown', onPointerDown); document.removeEventListener('keydown', onKeyDown); };
  }, []);
  const [health, setHealth] = useState<Health>('checking');
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    setHealth('checking');
    const timeout = window.setTimeout(() => controller.abort(), 6000);
    fetch('/api/health', { signal: controller.signal })
      .then(async response => {
        if (!response.ok) throw new Error('Unavailable');
        const body = await response.json();
        setHealth(body.status === 'UP' && body.database === 'UP' && body.vectorExtension === 'UP' ? 'connected' : 'unavailable');
      })
      .catch(() => { setHealth('unavailable'); })
      .finally(() => window.clearTimeout(timeout));
    return () => { controller.abort(); window.clearTimeout(timeout); };
  }, [attempt]);
  return <div className="app reference-workspace ui-root">
    <aside className="sidebar" aria-label="Workspace navigation">
      <div className="sidebar-brand"><Brand/><details ref={mobileRef} className="mobile-navigation"><summary aria-label="Toggle navigation"><Menu size={22}/></summary><nav aria-label="Mobile navigation" onClick={closeMobile}><Link to="/">Dashboard</Link><Link to="/collections">Collections</Link><Link to="/chats">Conversations</Link><Link to="/documents">All documents</Link><Link to="/settings">Settings</Link></nav></details></div>
      <Link className={"dashboard-nav " + (overview ? "active" : "")} to="/"><House size={20}/>Dashboard</Link>
      <Link to="/settings" className="workspace-switch" title="Open profile settings"><span className="workspace-avatar">D</span><div>My workspace<small>Personal workspace</small></div><ChevronRight size={14}/></Link>
      <span className="nav-label">WORKSPACE</span>
      <nav aria-label="Primary navigation">
        <Link className={"nav-item " + (location.pathname.startsWith("/collections") ? "active" : "")} to="/collections"><Folder size={18}/>Collections</Link>
        <Link className={"nav-item " + (chats ? "active" : "")} to="/chats"><MessageSquare size={18}/>Conversations</Link>
        <Link className={"nav-item " + (allDocuments ? "active" : "")} to="/documents" aria-current={allDocuments ? 'page' : undefined}><FileText size={18}/>All documents</Link><span className="nav-context"><FileCheck2 size={16}/><span>Sources & feedback<small>Inside your conversations</small></span></span></nav>
      <div className="sidebar-bottom"><div className="sidebar-discover"><span className="discover-symbol"><Rocket size={42}/><Sparkles size={20}/></span><strong>Ready to ask your documents?</strong><p>Upload a file to a collection, then ask in plain language.</p><LinkButton variant="primary" size="md" to="/collections">Open collections<ArrowRight size={14}/></LinkButton></div><div className="privacy-card"><ShieldCheck size={20}/><strong>Your knowledge, kept private</strong><p>Only you can access your collections. Answers include sources you can inspect.</p></div>
        <Link className={"nav-item " + (settings ? "active" : "")} to="/settings"><Settings size={18}/>Settings</Link>
        <Link to="/settings" className="profile"><span className="workspace-avatar">{user?.displayName.trim().charAt(0).toUpperCase() || 'D'}</span><div>{user?.displayName}<small>{user?.email}</small></div><ChevronRight size={14}/></Link><Button variant="ghost" size="icon" className="sidebar-signout" disabled={loggingOut} onClick={signOut} aria-label="Sign out" loading={loggingOut}><LogOut size={18}/></Button></div>
    </aside>
    <div className="main-area"><header className="topbar"><Link to="/collections" className="workspace-browse"><Search size={19}/><span>Explore your document collections</span><ArrowRight size={15}/></Link><div className="account-menu"><details ref={profileRef} className="profile-dropdown"><summary><span className="account-avatar" aria-hidden="true">{user?.displayName.trim().charAt(0).toUpperCase() || 'D'}</span><span>{user?.displayName}</span><span className="sr-only">Open profile menu</span><ChevronDown size={14}/></summary><div className="profile-dropdown-panel"><strong>{user?.displayName}</strong><small>{user?.email}</small><Link to="/settings" onClick={closeProfile}><Settings size={16}/>Profile settings</Link><span><ShieldCheck size={14}/>Private workspace</span></div></details><Button variant="secondary" size="sm" className="mobile-signout" disabled={loggingOut} onClick={signOut} loading={loggingOut}>{loggingOut?"Signing out…":"Sign out"}</Button></div></header>
      <main>{logoutError && <p role="alert" className="form-error">{logoutError}</p>}{overview ? <Dashboard health={health} onRecheck={() => setAttempt(value => value + 1)}/> : settings ? <ProfilePage/> : chats ? <ChatsPanel/> : allDocuments ? <AllDocumentsPage/> : <><div className="screen-location"><Link to="/">Workspace</Link><ChevronRight size={12}/><span>Collections</span></div>{!collectionDetail && <div className="library-heading"><div><span className="screen-eyebrow"><Folder size={13}/>YOUR KNOWLEDGE LIBRARY</span><h1>Your document library.</h1><p>Create private collections, upload files, and ask questions with answers tied to exact sources.</p></div><span className="library-heading-art" aria-hidden="true"><FileCheck2 size={44}/><Sparkles size={22}/></span></div>}<CollectionsPanel/></>}
        <footer className="status-bar"><div role="status" aria-live="polite"><span className={'status-dot '+health}/><strong>{health === 'connected' ? 'Foundation services connected' : health === 'checking' ? 'Checking foundation services…' : 'Foundation services unavailable'}</strong><span className="status-detail">{health === 'connected' ? 'Backend · PostgreSQL · pgvector' : 'Check the backend and database'}</span></div><Button variant="ghost" size="sm" onClick={()=>setAttempt(value=>value+1)} disabled={health==='checking'} aria-label="Recheck service health"><RefreshCw size={14}/><span>Recheck</span></Button></footer>
        <div className="page-footnote"><Database size={13}/>Private document workspace · Answers grounded in your sources.<a href="https://github.com/pgvector/pgvector" target="_blank" rel="noreferrer">About pgvector <ArrowUpRight size={12}/></a></div>
      </main>
    </div>
  </div>;
}
