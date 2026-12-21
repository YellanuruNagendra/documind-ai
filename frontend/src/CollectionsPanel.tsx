import PageSearch from './ui/PageSearch';
import CollectionVisual from './ui/CollectionVisual';
import { LinkButton, Button } from './ui/Button';
import { useEffect, useState, useRef, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { Folder, Plus, Pencil, Trash2, X, ChevronLeft, ChevronRight, ArrowUpRight, Layers3 } from './ui/icons';
import { api } from './api';
import DocumentPanel from './DocumentPanel';
import QuestionPanel from './QuestionPanel';
import SemanticSearchPanel from './SemanticSearchPanel';
interface Collection { id: string; name: string; description: string; createdAt: string; updatedAt: string }
export interface CollectionPage { items: Collection[]; page: number; size: number; total: number }
export default function CollectionsPanel({ overview = false, onPage }: { overview?: boolean; onPage?: (page: CollectionPage) => void }) {
  const [query, setQuery] = useState('');
  const dialog = useRef<HTMLDialogElement>(null);
  const { id } = useParams(); const navigate = useNavigate();
  const [data, setData] = useState<CollectionPage | null>(null); const [detail, setDetail] = useState<Collection | null>(null);
  const [page, setPage] = useState(0); const [reload, setReload] = useState(0); const [loading, setLoading] = useState(true);
  const [error, setError] = useState(''); const [busy, setBusy] = useState(false);
  const [editor, setEditor] = useState<Collection | 'new' | null>(null); const [deleting, setDeleting] = useState<Collection | null>(null);
  const [name, setName] = useState(''); const [description, setDescription] = useState('');
  useEffect(()=>{
    let active = true; setLoading(true); setError(''); setDetail(null);
    const load = id ? api<Collection>(`/api/collections/${id}`).then(value=>{if(active)setDetail(value);})
      : api<CollectionPage>(`/api/collections?page=${page}&size=${overview ? 3 : 6}`).then(value=>{if(active){setData(value);onPage?.(value);}});
    load.catch(error=>{if(active)setError(error.message);}).finally(()=>{if(active)setLoading(false);});
    return ()=>{active=false;};
  },[id,page,reload,onPage,overview]);
  function edit(collection: Collection | 'new') { setEditor(collection);setName(collection==='new'?'':collection.name);setDescription(collection==='new'?'':collection.description);setError(''); }
  useEffect(() => { if (editor || deleting) dialog.current?.showModal(); }, [editor, deleting]);
  async function save(event: FormEvent) {
    event.preventDefault(); if(!editor)return; setBusy(true);setError('');
    try {
      await api(editor==='new'?'/api/collections':`/api/collections/${editor.id}`,{method:editor==='new'?'POST':'PATCH',body:JSON.stringify({name,description})});
      setEditor(null);setReload(value=>value+1);
    } catch(error) {setError(error instanceof Error?error.message:'Unable to save collection.');} finally {setBusy(false);}
  }
  async function startChat() {
    if (!detail || busy) return; setBusy(true); setError('');
    try { const chat = await api<{ id: string }>(`/api/collections/${detail.id}/chats`, { method: 'POST', body: '{}' }); navigate(`/chats/${chat.id}`); }
    catch (error) { setError(error instanceof Error ? error.message : 'Unable to create conversation.'); } finally { setBusy(false); }
  }
  async function remove() {
    if(!deleting)return;setBusy(true);setError('');
    try {await api(`/api/collections/${deleting.id}`,{method:'DELETE'});setDeleting(null);if(id)navigate('/collections');else if(page>0 && data?.items.length===1)setPage(value=>value-1);else setReload(value=>value+1);}
    catch(error){setError(error instanceof Error?error.message:'Unable to delete collection.');}finally{setBusy(false);}
  }
  return <section className={"collection-panel" + (overview ? " dashboard-collections" : "")}><div className="section-heading"><div>{id && <Link className="back-link" to="/collections">← All collections</Link>}{id ? <span className="section-heading-title">Collection details</span> : <h2>Your collections</h2>}{!id && data && <small>{data.total} private {data.total===1?'collection':'collections'}</small>}</div><div className="collection-header-actions">{overview && <LinkButton variant="ghost" size="sm" to="/collections">View all<ChevronRight size={14}/></LinkButton>}<Button variant="primary" size="md" onClick={()=>edit('new')}><Plus size={16}/>New collection</Button></div></div>
    {error && <div className="form-error" role="alert">{error} {!editor && !deleting && <Button variant="ghost" size="sm" onClick={()=>setReload(value=>value+1)}>Retry</Button>}</div>}
    {!id && !overview && data && <PageSearch value={query} onChange={setQuery} label="Search collections"/>}
    {loading ? <p role="status" className="muted">Loading collections…</p> : id && detail ? <div className="collection-detail"><header className="collection-identity"><span className="collection-identity-icon"><Folder size={34}/></span><div><span className="screen-eyebrow">YOUR PRIVATE COLLECTION</span><h1>{detail.name}</h1><p className="collection-description">{detail.description || 'No description yet.'}</p><p className="muted">Created {new Date(detail.createdAt).toLocaleDateString()}</p></div><div className="collection-actions"><Button variant="secondary" size="sm" onClick={()=>edit(detail)}><Pencil size={14}/>Edit collection</Button><Button variant="danger" size="md" onClick={()=>setDeleting(detail)}><Trash2 size={14}/>Delete collection</Button></div></header><div className="collection-chat-start"><div><h2>Keep the conversation going</h2><p>Save questions, follow-ups, answers and sources in a private conversation.</p></div><Button variant="primary" size="md" disabled={busy} onClick={startChat}>Chat with this collection</Button><LinkButton variant="ghost" size="sm" to={`/chats?collectionId=${detail.id}`}>View conversations</LinkButton></div><SemanticSearchPanel key={"search-"+detail.id} collectionId={detail.id}/><QuestionPanel key={"question-"+detail.id} collectionId={detail.id}/><DocumentPanel key={detail.id} collectionId={detail.id}/></div>
      : !id && data && data.items.length ? <><div className="collection-cards">{data.items.filter(collection => overview || `${collection.name} ${collection.description}`.toLocaleLowerCase().includes(query.toLocaleLowerCase())).map(collection=><article key={collection.id}><Link to={`/collections/${collection.id}`}><CollectionVisual name={collection.name}/><span className="collection-card-kind">PRIVATE COLLECTION<ArrowUpRight size={14} aria-hidden="true"/></span><h3>{collection.name}</h3><p className="collection-description">{collection.description || 'Add a description to this collection.'}</p><small>Created {new Date(collection.createdAt).toLocaleDateString()}</small></Link><div className="collection-actions"><Button variant="ghost" size="sm" aria-label={`Edit ${collection.name}`} onClick={()=>edit(collection)}><Pencil size={14}/>Edit</Button><Button variant="danger" size="sm" aria-label={`Delete ${collection.name}`} onClick={()=>setDeleting(collection)}><Trash2 size={14}/>Delete</Button></div></article>)}<Button variant="tile" size="sm" className="collection-create-tile" onClick={()=>edit('new')}><span><Plus size={30}/></span><strong>New collection</strong><small>A fresh space for your next idea</small><span className="sr-only">Create another collection</span></Button></div>{!overview && query && !data.items.some(collection => `${collection.name} ${collection.description}`.toLocaleLowerCase().includes(query.toLocaleLowerCase())) && <p className="muted" role="status">No matching collections on this page.</p>}<div className="pagination"><Button variant="secondary" size="sm" disabled={page===0} onClick={()=>setPage(value=>value-1)}><ChevronLeft size={14}/>Previous</Button><span>Page {page+1} of {Math.max(1,Math.ceil(data.total/data.size))}</span><Button variant="secondary" size="sm" disabled={(page+1)*data.size>=data.total} onClick={()=>setPage(value=>value+1)}>Next<ChevronRight size={14}/></Button></div></>
      : !id && !error && <div className="empty-state collection-empty"><span className="collection-empty-art" aria-hidden="true"><Layers3 size={49}/><Folder size={25}/></span><h3>A home for every idea</h3><p>Organize study notes, research, or team knowledge into private collections.</p><Button variant="secondary" size="sm" onClick={()=>edit('new')}><Plus size={16}/>Create your first collection</Button></div>}
    {(editor || deleting) && <div className="modal-backdrop"><dialog ref={dialog} aria-modal="true" aria-labelledby="dialog-title" onCancel={event=>{event.preventDefault();if(!busy){setEditor(null);setDeleting(null);}}}><div className="section-heading"><h2 id="dialog-title">{deleting?'Delete collection?':editor==='new'?'New collection':'Edit collection'}</h2><Button variant="ghost" size="icon" disabled={busy} aria-label="Close dialog" onClick={()=>{setEditor(null);setDeleting(null);}}><X size={18}/></Button></div>
      {deleting ? <><p>Delete “{deleting.name}” and all its documents, files and indexed text? This cannot be undone.</p>{error && <p role="alert" className="form-error">{error}</p>}<div className="collection-actions"><Button variant="secondary" size="sm" disabled={busy} onClick={()=>setDeleting(null)}>Cancel</Button><Button variant="danger" size="md" disabled={busy} onClick={remove} loading={busy}>{busy?'Deleting…':'Delete permanently'}</Button></div></> : <form onSubmit={save}><label>Name<input autoFocus required maxLength={120} value={name} onChange={event=>setName(event.target.value)}/></label><label>Description<textarea maxLength={2000} rows={4} value={description} onChange={event=>setDescription(event.target.value)}/></label>{error && <p className="form-error" role="alert">{error}</p>}<Button variant="primary" size="md" disabled={busy} loading={busy}>{busy?'Saving…':'Save collection'}</Button></form>}
    </dialog></div>}
  </section>;
}
