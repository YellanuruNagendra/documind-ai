import { LinkButton, Button } from './ui/Button';
import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { ArrowRight, Check, CircleHelp, FileCheck2, FileText, FolderOpen, MessageSquare, RefreshCw, ShieldCheck, Sparkles, Upload } from './ui/icons';
import { api } from './api';
import { useAuth } from './AuthContext';
import CollectionsPanel, { type CollectionPage } from './CollectionsPanel';
import type { ChatSession } from './chatTypes';
import StorageMeter from './StorageMeter';

interface DashboardProps { health: 'checking' | 'connected' | 'unavailable'; onRecheck: () => void }
interface ChatPage { items: ChatSession[]; total: number }

export default function Dashboard({ health, onRecheck }: DashboardProps) {
  const { user } = useAuth();
  const [collections, setCollections] = useState<CollectionPage | null>(null);
  const [conversations, setConversations] = useState<ChatPage | null>(null);
  const [chatError, setChatError] = useState(false);
  const [chatRevision, setChatRevision] = useState(0);
  const [documentCount, setDocumentCount] = useState<number | null>(null);
  const [documentError, setDocumentError] = useState(false);
  useEffect(() => {
    const controller = new AbortController(); setChatError(false);
    api<ChatPage>('/api/chats?page=0&size=4', { signal: controller.signal })
      .then(value => { if (!controller.signal.aborted) setConversations(value); })
      .catch(() => { if (!controller.signal.aborted) { setConversations(null); setChatError(true); } });
    return () => controller.abort();
  }, [chatRevision]);
  useEffect(() => {
    const controller = new AbortController(); setDocumentCount(null); setDocumentError(false);
    if (collections) Promise.all(collections.items.map(collection => api<{ total: number }>(`/api/collections/${collection.id}/documents?page=0&size=1`, { signal: controller.signal })))
      .then(pages => { if (!controller.signal.aborted) setDocumentCount(pages.reduce((total, page) => total + page.total, 0)); })
      .catch(() => { if (!controller.signal.aborted) setDocumentError(true); });
    return () => controller.abort();
  }, [collections]);
  const firstName = user?.displayName.trim().split(/\s+/)[0] || 'there';
  return <div className="dashboard-grid">
    <div className="dashboard-main">
    <section className="dashboard-welcome" aria-labelledby="dashboard-title">
      <div className="dashboard-welcome-copy"><span className="screen-eyebrow"><Sparkles size={13}/>PRIVATE DOCUMENT WORKSPACE</span><h1 id="dashboard-title">Welcome back, {firstName}</h1><p>Ask your documents. Get clear, grounded answers with sources.</p><p className="hero-description">Upload PDF, DOCX, or TXT files, then search or chat with your private knowledge base. Every answer stays traceable to the exact page.</p><LinkButton variant="primary" size="md" to="/collections"><Upload size={16}/>Upload documents<ArrowRight size={16}/></LinkButton><small>PDF, DOCX & TXT · Source-backed · Private by default</small></div>
      <div className="dashboard-hero-art" aria-hidden="true"><img src="/images/knowledge-folder.webp" alt=""/></div>
    </section>
    <StorageMeter/>
    <div className="dashboard-library"><CollectionsPanel overview onPage={setCollections}/></div>
    <section className="dashboard-ask"><div className="dashboard-ask-heading"><Sparkles size={25}/><div><h2>Ask a Question</h2><p>Discover answers grounded in your documents, with sources you can inspect.</p></div></div><Link to="/collections" className="dashboard-question-link"><MessageSquare size={20}/><span>Choose a collection to ask your documents…</span><span className="dashboard-send"><ArrowRight size={19}/></span></Link><div className="dashboard-question-notes"><span><FileCheck2 size={13}/>Traceable sources</span><span><ShieldCheck size={13}/>Private collections</span><span>Built around your knowledge</span></div></section>
    </div>
    <aside className="dashboard-side" aria-label="Workspace insights">
    <section className="dashboard-summary" aria-label="Workspace summary">
      <div className="summary-card summary-blue"><span className="summary-icon"><FileText size={23}/></span><div><strong>{documentCount ?? '—'}</strong><span>Documents in view</span><small>{documentError ? 'Count unavailable' : 'In the collections shown below'}</small></div></div>
      <div className="summary-card summary-peach"><span className="summary-icon"><FolderOpen size={23}/></span><div><strong>{collections?.total ?? '—'}</strong><span>Private collections</span><small>Your organized knowledge</small></div></div>
      <div className="summary-card summary-purple"><span className="summary-icon"><MessageSquare size={23}/></span><div><strong>{conversations?.total ?? '—'}</strong><span>Conversations</span><small>{chatError ? 'Count unavailable' : 'Questions, answers & follow-ups'}</small></div></div>
      <div className="summary-card summary-mint"><span className="summary-icon"><ShieldCheck size={23}/></span><div><strong className="summary-word">Just yours</strong><span>Private by design</span><small>Owner-only document access</small></div></div>
    </section>
    <div className="dashboard-rail">
      <section className="dashboard-recent"><div className="section-heading"><h2><MessageSquare size={18}/>Recent conversations</h2><LinkButton variant="ghost" size="sm" to="/chats"  aria-label="View all conversations">View all<ArrowRight size={14}/></LinkButton></div>
        {chatError ? <div className="dashboard-quiet"><CircleHelp size={25}/><p>Conversations are unavailable right now.</p><Button variant="ghost" size="sm" onClick={() => setChatRevision(value => value + 1)}>Retry conversations</Button></div> : !conversations ? <p role="status" className="muted">Loading conversations…</p> : conversations.items.length ? <div className="recent-conversations">{conversations.items.map(chat => <Link key={chat.id} to={`/chats/${chat.id}`}><span className="recent-icon"><MessageSquare size={17}/></span><div><strong>{chat.title}</strong><small>{chat.collectionName}</small><time dateTime={chat.updatedAt}>Updated {new Date(chat.updatedAt).toLocaleDateString()}</time></div><ArrowRight size={14}/></Link>)}</div> : <div className="dashboard-quiet"><MessageSquare size={27}/><h3>A little curiosity goes a long way.</h3><p>Your saved conversations will appear here.</p><LinkButton variant="ghost" size="sm" to="/collections" >Choose a collection<ArrowRight size={13}/></LinkButton></div>}
      </section>
      <section className="dashboard-services"><div className="section-heading"><h2><Sparkles size={18}/>System status</h2><Button variant="ghost" size="sm" disabled={health === 'checking'} onClick={onRecheck} aria-label="Recheck dashboard services"><RefreshCw size={13}/>Recheck</Button></div>{['Backend API', 'Database', 'Vector store'].map(name => <div className="service-line" key={name}><span className={'service-indicator service-' + health}>{health === 'connected' ? <Check size={14}/> : <CircleHelp size={14}/>}</span><div><strong>{name}</strong><small>{health === 'connected' ? 'Connected' : health === 'checking' ? 'Checking…' : 'Not verified'}</small></div><span className={'service-pulse service-' + health} aria-hidden="true"/></div>)}</section>
    </div>
    </aside>
  </div>;
}
