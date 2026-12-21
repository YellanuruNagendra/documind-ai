import DevelopmentNote from './ui/DevelopmentNote';
import AnswerProviderNote from './ui/AnswerProviderNote';
import { Button, LinkButton } from './ui/Button';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { Brain, ChevronLeft, ChevronRight, FileText, LockKeyhole, MessageSquare, Pencil, Send, Sparkles, Trash2, X } from './ui/icons';
import { api } from './api';
import SourceViewer, { type SourceTarget } from './SourceViewer';
import FeedbackControl from './FeedbackControl';
import type { ChatMessage, ChatSession, Feedback, MessagePage } from './chatTypes';
interface SessionPage { items: ChatSession[]; page: number; size: number; total: number }
const merge = (previous: ChatMessage[], added: ChatMessage[]) => [...new Map([...previous, ...added].map(message => [message.id, message])).values()].sort((a, b) => a.sequence - b.sequence);
export default function ChatsPanel() {
  const { chatId } = useParams(); const [search] = useSearchParams(); const filter = search.get('collectionId'); const navigate = useNavigate();
  const [list, setList] = useState<SessionPage | null>(null); const [page, setPage] = useState(0); const [chat, setChat] = useState<ChatSession | null>(null);
  const [messages, setMessages] = useState<ChatMessage[]>([]); const [before, setBefore] = useState<number | null>(null); const [older, setOlder] = useState(false);
  const [draft, setDraft] = useState(''); const [pending, setPending] = useState<{ clientRequestId: string; content: string } | null>(null);
  const [busy, setBusy] = useState(false); const [loading, setLoading] = useState(true); const [error, setError] = useState(''); const [revision, setRevision] = useState(0);
  const [filterName, setFilterName] = useState<string | null>(null); const [pollError, setPollError] = useState('');
  const [source, setSource] = useState<SourceTarget | null>(null); const [editing, setEditing] = useState(false); const [title, setTitle] = useState(''); const [deleting, setDeleting] = useState(false);
  const viewAbort = useRef<AbortController | null>(null); const dialog = useRef<HTMLDialogElement>(null); const sendAbort = useRef<AbortController | null>(null); const composer = useRef<HTMLTextAreaElement>(null); const transcript = useRef<HTMLDivElement>(null);
  useEffect(() => { if (deleting) dialog.current?.showModal(); }, [deleting]);
  useEffect(() => { setDraft(''); }, [chatId]);
  useEffect(() => {
    const controller = new AbortController(); viewAbort.current = controller; setLoading(true); setError(''); setMessages([]); setChat(null); setSource(null); setPending(null); setBusy(false); setEditing(false); setFilterName(null); setPollError('');
    async function load() {
      try {
        if (chatId) {
          const [session, history] = await Promise.all([api<ChatSession>(`/api/chats/${chatId}`, { signal: controller.signal }), api<MessagePage>(`/api/chats/${chatId}/messages`, { signal: controller.signal })]);
          if (controller.signal.aborted) return; setChat(session); setTitle(session.title); setMessages(previous => merge(previous, history.items)); setBefore(history.nextBefore);

        } else {
          const [result, collection] = await Promise.all([
            api<SessionPage>(`/api/chats?page=${page}&size=12${filter ? `&collectionId=${encodeURIComponent(filter)}` : ''}`, { signal: controller.signal }),
            filter ? api<{ name: string }>(`/api/collections/${filter}`, { signal: controller.signal }).catch(() => null) : Promise.resolve(null),
          ]);
          if (!controller.signal.aborted) { setList(result); setFilterName(collection?.name ?? null); }
        }
      } catch (error) { if (!controller.signal.aborted) setError(error instanceof Error ? error.message : 'Unable to open conversations.'); }
      finally { if (!controller.signal.aborted) setLoading(false); }
    }
    load();
    const changed = () => { setSource(null); setRevision(value => value + 1); }; window.addEventListener('documentschanged', changed);
    return () => { controller.abort(); sendAbort.current?.abort(); sendAbort.current = null; window.removeEventListener('documentschanged', changed); };
  }, [chatId, filter, page, revision]);
  async function refresh() {
    if (!chatId) return;
    const context = viewAbort.current; if (!context || context.signal.aborted) return;
    const [history, current] = await Promise.all([api<MessagePage>(`/api/chats/${chatId}/messages`, { signal: context.signal }), api<ChatSession>(`/api/chats/${chatId}`, { signal: context.signal })]);
    if (context.signal.aborted) return; setMessages(previous => merge(previous, history.items)); setBefore(previous => previous === null ? history.nextBefore : Math.min(previous, history.nextBefore ?? previous)); setChat(current); setTitle(current.title);
  }
  const hasPending = messages.some(message => message.status === 'PROCESSING');
  async function checkAnswer() {
    try { await refresh(); setPollError(''); }
    catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') return;
      setPollError(error instanceof Error ? error.message : 'Connection interrupted while checking for the answer.');
    }
  }
  useEffect(() => { if (transcript.current) transcript.current.scrollTop = transcript.current.scrollHeight; }, [loading, messages.at(-1)?.id, messages.at(-1)?.status, pending?.clientRequestId]);
  useEffect(() => {
    if (!chatId || busy || !hasPending) return;
    const timer = window.setInterval(() => { void checkAnswer(); }, 1800);
    return () => window.clearInterval(timer);
  }, [chatId, busy, hasPending]);
  async function send(event: FormEvent) {
    event.preventDefault(); if (!chatId || busy || !draft.trim() || messages.some(message => message.status === 'PROCESSING')) return;
    const input = { clientRequestId: crypto.randomUUID(), content: draft.trim() }; setPending(input); setDraft(''); setBusy(true); setError('');
    const controller = new AbortController(); sendAbort.current = controller;
    const timeout = window.setTimeout(() => controller.abort(), 240000);
    try { const turn = await api<{ user: ChatMessage; assistant: ChatMessage }>(`/api/chats/${chatId}/messages`, { method: 'POST', body: JSON.stringify(input), signal: controller.signal }); if (!controller.signal.aborted) setMessages(previous => merge(previous, [turn.user, turn.assistant])); }
    catch (error) { if (sendAbort.current === controller) { setDraft(input.content); setError(controller.signal.aborted ? 'The request was interrupted. Refresh history to check whether it completed.' : error instanceof Error ? error.message : 'Unable to complete the answer.'); } }
    finally { window.clearTimeout(timeout); if (sendAbort.current === controller) { sendAbort.current = null; setBusy(false); setPending(null); try { await refresh(); setPollError(''); } catch (error) { if (!(error instanceof DOMException && error.name === 'AbortError')) setPollError(error instanceof Error ? error.message : 'Connection interrupted while checking for the answer.'); } composer.current?.focus(); } }
  }
  async function loadOlder() { if (!chatId || before === null) return; setOlder(true); setError(''); try { const history = await api<MessagePage>(`/api/chats/${chatId}/messages?before=${before}`); setMessages(previous => merge(previous, history.items)); setBefore(history.nextBefore); } catch (error) { setError(error instanceof Error ? error.message : 'Unable to load older messages.'); } finally { setOlder(false); } }
  async function rename(event: FormEvent) { event.preventDefault(); if (!chatId) return; setError(''); try { const value = await api<ChatSession>(`/api/chats/${chatId}`, { method: 'PATCH', body: JSON.stringify({ title }) }); setChat(value); setEditing(false); } catch (error) { setError(error instanceof Error ? error.message : 'Unable to rename conversation.'); } }
  async function remove() { if (!chatId) return; setError(''); try { await api(`/api/chats/${chatId}`, { method: 'DELETE' }); setDeleting(false); navigate('/chats'); } catch (error) { setError(error instanceof Error ? error.message : 'Unable to delete conversation.'); } }
  function feedback(id: string, value: Feedback | null) { setMessages(previous => previous.map(message => message.id === id ? { ...message, feedback: value } : message)); }
  const processing = busy || messages.some(message => message.status === 'PROCESSING');
  return <section className="chats-panel"><div className="section-heading"><div><Link className="back-link" to={chatId ? '/chats' : '/collections'}>{chatId ? '← All conversations' : '← Collections'}</Link><div className="conversation-heading"><span className="conversation-heading-icon" aria-hidden="true"><MessageSquare size={25}/></span><div><span className="screen-eyebrow">{chatId ? 'YOUR PRIVATE CONVERSATION' : 'KEEP THE GOOD QUESTIONS GOING'}</span><h1>{chatId ? chat?.title || 'Conversation' : 'Conversations'}</h1>{!chatId && <p>Pick up a thought. Discover something new.</p>}</div></div>{chat && <Link className="chat-scope" to={`/collections/${chat.collectionId}`}><LockKeyhole size={14}/>{chat.collectionName}</Link>}</div><div className="collection-actions">{chatId && chat ? <><Button variant="secondary" size="sm" onClick={() => { setEditing(value => !value); setTitle(chat.title); }}><Pencil size={14}/>Rename</Button><Button variant="danger" size="md" onClick={() => setDeleting(true)}><Trash2 size={14}/>Delete</Button></> : <LinkButton variant="secondary" size="sm" to="/collections">Choose a collection to chat</LinkButton>}</div></div>
    {!chatId && filter && <div className="chat-filter-note"><span><LockKeyhole size={14}/>Showing conversations from {filterName ? `“${filterName}”` : 'one collection'}.</span><LinkButton variant="secondary" size="sm" to="/chats">Show all conversations</LinkButton></div>}
    {editing && <form className="chat-rename" onSubmit={rename}><label htmlFor="conversation-title">Conversation title</label><input id="conversation-title" required maxLength={120} value={title} onChange={event => setTitle(event.target.value)}/><Button variant="secondary" size="sm" >Save title</Button><Button variant="ghost" size="sm" type="button"  onClick={() => setEditing(false)}><X size={14}/>Cancel</Button></form>}
    {error && <p className="form-error" role="alert">{error} <Button variant="ghost" size="sm" onClick={() => setRevision(value => value + 1)}>Refresh history</Button></p>}
    {pollError && <p className="form-error chat-poll-note" role="alert">{pollError} Checking again automatically. <Button variant="secondary" size="sm" onClick={() => void checkAnswer()}>Check now</Button></p>}
    {loading ? <p role="status">Loading conversations…</p> : chatId && chat ? <div className="chat-workspace">
      <div ref={transcript} className="chat-transcript" aria-label="Conversation messages" aria-live="polite">{before !== null && messages[0]?.sequence > 1 && <Button variant="secondary" size="sm" className="older-messages" disabled={older} onClick={loadOlder}>{older ? 'Loading…' : 'Load earlier messages'}</Button>}
        {messages.length === 0 && !pending && <div className="chat-empty"><span className="chat-empty-art"><Sparkles size={25}/><MessageSquare size={47}/></span><h2>Ask your documents</h2><p>Ask a question, compare passages, or follow up. Answers stay grounded in this collection and include source pages.</p></div>}
        {messages.map(message => <article className={`chat-message message-${message.role.toLowerCase()}`} key={message.id} aria-label={message.role === 'USER' ? 'Your message' : 'DocuMind answer'}><div className="message-meta"><span className={"message-avatar avatar-"+message.role.toLowerCase()} aria-hidden="true">{message.role === 'USER' ? 'Y' : <Brain size={16}/>}</span><strong>{message.role === 'USER' ? 'You' : 'DocuMind'}</strong><time dateTime={message.createdAt}>{new Date(message.createdAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}</time>{message.answer?.status === 'ABSTAINED' && <span className="pill">Insufficient evidence</span>}</div>
          {message.status === 'PROCESSING' ? <p role="status">Reading your documents and checking sources…</p> : <p className="message-content">{message.content}</p>}
          {message.status === 'FAILED' && <Button variant="ghost" size="sm" onClick={() => { const question = messages.find(item => item.clientRequestId === message.clientRequestId && item.role === 'USER'); if (question) { setDraft(question.content); composer.current?.focus(); } }}>Ask this question again</Button>}
          {!!message.answer?.citations.length && <div className="chat-sources">{message.answer.citations.map(citation => <details key={citation.number}><summary><FileText size={14}/>[{citation.number}] {citation.documentName}<span>{citation.pageKind === 'TEXT_PREVIEW' ? 'Text preview page' : 'Original PDF page'} {citation.pageStart}{citation.pageEnd !== citation.pageStart ? `–${citation.pageEnd}` : ''}</span></summary><blockquote>{citation.excerpt}</blockquote><Button variant="secondary" size="sm" onClick={() => setSource({ documentId: citation.documentId, pageStart: citation.pageStart, excerpt: citation.excerpt })}>Open cited page</Button></details>)}</div>}
          {message.answer && <AnswerProviderNote answer={message.answer}/>}
          {message.answer && <DevelopmentNote mode={message.answer}/>}
          {message.role === 'ASSISTANT' && message.status === 'COMPLETE' && <FeedbackControl key={`${message.id}-${message.feedback?.updatedAt || 'none'}`} message={message} onChange={value => feedback(message.id, value)}/>}
        </article>)}
        {pending && !messages.some(message => message.clientRequestId === pending.clientRequestId) && <><article className="chat-message message-user"><div className="message-meta"><strong>You</strong></div><p className="message-content">{pending.content}</p></article><article className="chat-message message-assistant"><p role="status">Reading your documents and checking sources…</p></article></>}
      </div>
      <form className="chat-composer" onSubmit={send}><label htmlFor="chat-question">Message your collection</label><textarea ref={composer} id="chat-question" rows={3} maxLength={2000} required value={draft} onChange={event => setDraft(event.target.value)} placeholder="Ask a question about your documents…" disabled={processing}/><div><small>Saved privately · Check the cited sources</small><Button variant="primary" size="md" disabled={processing || !draft.trim()} loading={processing}><Send size={16}/>{processing ? 'Answering…' : 'Send message'}</Button></div></form>
    </div> : !chatId && <><div className="conversation-list">{list?.items.map(item => <Link key={item.id} to={`/chats/${item.id}`}><MessageSquare size={21}/><div><h2>{item.title}</h2><p>{item.collectionName}</p><small>Updated {new Date(item.updatedAt).toLocaleString()}{item.processing ? ' · Answer in progress' : ''}</small></div><ChevronRight size={18}/></Link>)}</div>{list?.items.length === 0 && <div className="empty-state"><MessageSquare size={32}/><h2>Your conversations start with a collection</h2><p>Open a collection and choose “Chat with this collection”. Your questions, answers and source references will be saved here.</p><LinkButton variant="secondary" size="sm" to="/collections">Open collections</LinkButton></div>}{list && list.total > list.size && <div className="pagination"><Button variant="secondary" size="sm" disabled={page === 0} onClick={() => setPage(value => value - 1)}><ChevronLeft size={14}/>Previous</Button><span>Page {page + 1}</span><Button variant="secondary" size="sm" disabled={(page + 1) * list.size >= list.total} onClick={() => setPage(value => value + 1)}>Next<ChevronRight size={14}/></Button></div>}</>}
    {source && <SourceViewer key={`${source.documentId}-${source.pageStart}`} source={source} onClose={() => setSource(null)}/>}
    {deleting && <dialog ref={dialog} className="document-dialog" aria-labelledby="delete-chat-title" onCancel={event => { event.preventDefault(); setDeleting(false); }}><h2 id="delete-chat-title">Delete conversation?</h2><p>Delete this conversation, its messages and feedback? This cannot be undone.</p><div className="collection-actions"><Button variant="secondary" size="sm" onClick={() => setDeleting(false)}>Cancel</Button><Button variant="danger" size="md" onClick={remove}>Delete conversation permanently</Button></div></dialog>}
  </section>;
}
