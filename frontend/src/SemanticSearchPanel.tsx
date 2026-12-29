import { useEffect, useRef, useState, type FormEvent } from 'react';
import { api } from './api';
import { Button } from './ui/Button';
import { Search, Sparkles, RefreshCw } from './ui/icons';
import SourceViewer, { type SourceTarget } from './SourceViewer';
interface Status { configured: boolean; enabled: boolean; state: string; searchMode: string; indexedChunks: number; totalChunks: number; model: string|null; answerProvider: string; developmentAnswers: boolean; error: string|null }
interface Passage { documentId: string; chunkId: string; documentName: string; pageStart: number; pageEnd: number; pageKind: string; excerpt: string; similarity: number }
interface Results { searchMode: string; passages: Passage[] }
export default function SemanticSearchPanel({ collectionId }: { collectionId: string }) {
  const [status,setStatus]=useState<Status|null>(null);const [error,setError]=useState('');const [statusError,setStatusError]=useState('');const [question,setQuestion]=useState('');
  const [result,setResult]=useState<Results|null>(null);const [busy,setBusy]=useState(false);const [revision,setRevision]=useState(0);const [source,setSource]=useState<SourceTarget|null>(null);
  const mounted=useRef(true);
  useEffect(()=>{mounted.current=true;return()=>{mounted.current=false;};},[]);
  useEffect(()=>{const changed=(event:Event)=>{if((event as CustomEvent).detail?.collectionId===collectionId){setResult(null);setRevision(v=>v+1);}};window.addEventListener('documentschanged',changed);return()=>window.removeEventListener('documentschanged',changed);},[collectionId]);
  useEffect(()=>{
    const controller=new AbortController();let timer:number|undefined;
    async function load(){let value:Status|null=null;try {value=await api<Status>(`/api/collections/${collectionId}/search/status`,{signal:controller.signal});if(!controller.signal.aborted){setStatus(value);setStatusError('');}}
      catch(error){if(!controller.signal.aborted)setStatusError(error instanceof Error?error.message:'Search status unavailable. Retrying…');}
      finally {if(!controller.signal.aborted && (!value || value.configured || ['QUEUED','PROCESSING'].includes(value.state)))timer=window.setTimeout(load,4000);}}
    void load();return()=>{controller.abort();window.clearTimeout(timer);};
  },[collectionId,revision]);
  async function rebuild(){if(busy)return;setBusy(true);setError('');try {const value=await api<Status>(`/api/collections/${collectionId}/search/reindex`,{method:'POST'});if(mounted.current){setStatus(value);setRevision(v=>v+1);}}
    catch(error){if(mounted.current)setError(error instanceof Error?error.message:'Unable to rebuild search.');}finally{if(mounted.current)setBusy(false);}}
  async function disable(){if(busy)return;setBusy(true);setError('');try {const value=await api<Status>(`/api/collections/${collectionId}/search/semantic`,{method:'DELETE'});if(mounted.current){setStatus(value);setResult(null);setRevision(v=>v+1);}}
    catch(error){if(mounted.current)setError(error instanceof Error?error.message:'Unable to disable semantic search.');}finally{if(mounted.current)setBusy(false);}}
  async function find(event:FormEvent){event.preventDefault();if(busy)return;setBusy(true);setError('');setResult(null);try {const value=await api<Results>(`/api/collections/${collectionId}/search`,{method:'POST',body:JSON.stringify({question})});if(mounted.current)setResult(value);}
    catch(error){if(mounted.current)setError(error instanceof Error?error.message:'Search failed.');}finally{if(mounted.current)setBusy(false);}}
  const indexing=status && ['QUEUED','PROCESSING'].includes(status.state);
  return <section className="document-panel semantic-panel" aria-label="Semantic search">
    <div className="section-heading"><div><h2><Sparkles size={20}/>Search your documents</h2><small>{status?.searchMode==='SEMANTIC'?'Semantic + keyword search active':'Existing document search available'}</small></div>
      <div className="collection-actions">{status?.configured && <Button variant="secondary" size="sm" disabled={busy||!!indexing} loading={!!indexing} onClick={rebuild}><RefreshCw/>{indexing?'Building search…':status?.enabled?'Rebuild semantic index':'Enable semantic search'}</Button>}{status?.enabled && <Button variant="ghost" size="sm" disabled={busy} onClick={disable}>Use original search</Button>}</div></div>
    <p className="document-help">Find relevant passages even when your wording differs. Open a source to verify it, or use “Ask this collection” for an answer with citations.</p>
    {status && !status.configured && <p className="document-help">Meaning-based search needs extra setup on this deployment. Keyword passage search below remains available.</p>}
    {status?.developmentAnswers && <p className="document-help" role="status">Search can find passages, but AI answers still use a development adapter. Configure OpenRouter for natural-language answers.</p>}
    {indexing && <div className="semantic-progress" role="status"><span>{status.indexedChunks} of {status.totalChunks} passages indexed. The previous search index stays available.</span><progress max={Math.max(1,status.totalChunks)} value={Math.min(status.indexedChunks,status.totalChunks)} aria-label="Semantic indexing progress"/></div>}
    {status?.error && <p className="document-error">{status.error}</p>}
    {statusError && <p className="form-error" role="alert">{statusError} <Button variant="ghost" size="sm" onClick={()=>{setStatusError('');setRevision(v=>v+1);}}>Retry status</Button></p>}
    {error && <p className="form-error" role="alert">{error}</p>}
    <form className="semantic-form" onSubmit={find}><label htmlFor={`semantic-${collectionId}`}>{status?.configured?'Search by meaning':'Search passages'}</label><div><input id={`semantic-${collectionId}`} required maxLength={2000} value={question} placeholder="For example: yearly vacation allowance" onChange={e=>setQuestion(e.target.value)}/><Button variant="primary" disabled={busy||!question.trim()} loading={busy} type="submit"><Search/>Find passages</Button></div></form>
    {result && <div className="answer-sources semantic-results" aria-label="Matching document passages"><h3>{result.searchMode==='SEMANTIC'?'Semantic search results':'Document search results'}</h3><p className="document-help">These are source passages, not an AI-generated answer.</p>{!result.passages.length && <p role="status">No relevant passages found.</p>}{result.passages.map(p=><article key={p.chunkId}><strong>{p.documentName}</strong><small>{p.pageKind==='TEXT_PREVIEW'?'Text preview':'Original PDF'} {p.pageStart===p.pageEnd?`page ${p.pageStart}`:`pages ${p.pageStart}–${p.pageEnd}`}</small><blockquote>{p.excerpt}</blockquote><Button variant="secondary" size="sm" onClick={()=>setSource({documentId:p.documentId,pageStart:p.pageStart,excerpt:p.excerpt})}>Open source</Button></article>)}</div>}
    {source && <SourceViewer source={source} onClose={()=>setSource(null)}/>}
  </section>;
}
