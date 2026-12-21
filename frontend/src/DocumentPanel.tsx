import DocumentUploader from './upload/DocumentUploader';
import PageSearch from './ui/PageSearch';
import { Button } from './ui/Button';
import { useEffect, useRef, useState } from 'react';
import { Download, FileText, RefreshCw, Trash2, X } from './ui/icons';
import { api } from './api';
import SourceViewer, { type SourceTarget } from './SourceViewer';
interface Document { id: string; name: string; mimeType: string; size: number; status: string; pageKind: string | null; pageCount: number | null; chunkCount: number; embeddingProvider: string | null; errorMessage: string | null; createdAt: string; ocrPageCount?: number }
interface DocumentPage { items: Document[]; page: number; size: number; total: number }
interface Chunk { id: string; text: string; pageStart: number; pageEnd: number; tokenCount: number }
interface ChunkPage { items: Chunk[]; page: number; size: number; total: number }
export default function DocumentPanel({ collectionId }: { collectionId: string }) {
  const [query, setQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState('ALL');
  const [data, setData] = useState<DocumentPage | null>(null); const [page, setPage] = useState(0); const [revision, setRevision] = useState(0);
  const [error, setError] = useState(''); const [busy, setBusy] = useState(false); const [loading, setLoading] = useState(true);
  const [deleting, setDeleting] = useState<Document | null>(null); const dialog = useRef<HTMLDialogElement>(null);
  const [inspecting, setInspecting] = useState<Document | null>(null); const [chunks, setChunks] = useState<ChunkPage | null>(null); const [chunkPage, setChunkPage] = useState(0); const [chunkError, setChunkError] = useState(''); const [chunkRevision, setChunkRevision] = useState(0);
  const [source, setSource] = useState<SourceTarget | null>(null);
  useEffect(() => {
    let active = true; let timer: number | undefined; setLoading(true);
    async function load() {
      try {
        const result = await api<DocumentPage>(`/api/collections/${collectionId}/documents?page=${page}&size=10`);
        if (!active) return;
        setData(result);
        if (result.items.some(item => ['QUEUED', 'PROCESSING', 'DELETING'].includes(item.status))) timer = window.setTimeout(load, 2000);
      } catch (error) { if (active) setError(error instanceof Error ? error.message : 'Unable to load documents.'); }
      finally { if (active) setLoading(false); }
    }
    load(); return () => { active = false; window.clearTimeout(timer); };
  }, [collectionId, page, revision]);
  useEffect(() => { if (deleting) dialog.current?.showModal(); }, [deleting]);
  useEffect(() => {
    let active = true; setChunks(null); setChunkError('');
    if (inspecting) api<ChunkPage>(`/api/documents/${inspecting.id}/chunks?page=${chunkPage}&size=10`).then(value => { if (active) setChunks(value); })
      .catch(error => { if (active) setChunkError(error instanceof Error ? error.message : 'Unable to load extracted passages.'); });
    return () => { active = false; };
  }, [inspecting, chunkPage, chunkRevision]);
  function documentsChanged() { window.dispatchEvent(new CustomEvent('documentschanged', { detail: { collectionId } })); }
  function uploadsChanged() { documentsChanged(); setRevision(value => value + 1); }
  async function remove() {
    if (!deleting) return; setBusy(true); setError('');
    try { await api(`/api/documents/${deleting.id}`, { method: 'DELETE' }); if (inspecting?.id === deleting.id) setInspecting(null); setDeleting(null); if (page > 0 && data?.items.length === 1) setPage(value => value - 1); }
    catch (error) { setError(error instanceof Error ? error.message : 'Deletion failed.'); setDeleting(null); }
    finally { documentsChanged(); setBusy(false); setRevision(value => value + 1); }
  }
  async function download(document: Document, preview = false) {
    setError('');
    try {
      const blob = await api<Blob>(`/api/documents/${document.id}/file?preview=${preview}`, {}, 'blob');
      const url = URL.createObjectURL(blob); const anchor = window.document.createElement('a'); anchor.href = url; anchor.download = preview ? 'source-preview.pdf' : document.name;
      anchor.click(); window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (error) { setError(error instanceof Error ? error.message : 'Download failed.'); }
  }
  async function retry(document: Document) {
    setError(''); setBusy(true);
    try { await api(`/api/documents/${document.id}/retry`, { method: 'POST' }); }
    catch (error) { setError(error instanceof Error ? error.message : 'Retry failed.'); }
    finally { documentsChanged(); setBusy(false); setRevision(value => value + 1); }
  }
  return <section className="document-panel" aria-label="Collection documents">
    <div className="section-heading"><div><h2><FileText size={20}/>Documents</h2><small>{data?.total ?? '…'} files in this private collection</small></div><Button variant="ghost" size="sm" aria-label="Refresh documents" onClick={() => { setError(''); setRevision(value => value + 1); }}><RefreshCw size={16}/>Refresh</Button></div>
    <DocumentUploader collectionId={collectionId} busy={busy} onBusyChange={setBusy} onError={setError} onChanged={uploadsChanged}/>
    <p className="document-help">PDFs keep original page numbers. DOCX/TXT receive labeled text preview pages. Scanned PDF pages are recognized with OCR when enabled. Recognition may contain errors; check the original page.</p>
    {error && <p role="alert" className="form-error">{error}</p>}
    {loading && <p role="status">Loading documents…</p>}
    {data && data.items.length > 0 && <div className="document-filters"><PageSearch value={query} onChange={setQuery} label="Search documents"/><label className="status-filter">Processing status<select aria-label="Processing status" value={statusFilter} onChange={event => setStatusFilter(event.target.value)}><option value="ALL">All statuses</option>{['QUEUED', 'PROCESSING', 'READY', 'FAILED', 'OCR_REQUIRED', 'DELETING'].map(status => <option key={status} value={status}>{status.replaceAll('_', ' ')}</option>)}</select></label></div>}
    {data && data.items.length > 0 && !data.items.some(document => document.name.toLocaleLowerCase().includes(query.toLocaleLowerCase()) && (statusFilter === 'ALL' || document.status === statusFilter)) && <p role="status" className="muted">No matching documents on this page.</p>}
    <div className="document-list">{data?.items.filter(document => document.name.toLocaleLowerCase().includes(query.toLocaleLowerCase()) && (statusFilter === 'ALL' || document.status === statusFilter)).map(document => <article key={document.id}><div className="document-title"><FileText size={23}/><div><h3>{document.name}</h3><small>{(document.size / 1024).toFixed(1)} KiB · {new Date(document.createdAt).toLocaleDateString()}</small></div><span className={`document-status status-${document.status.toLowerCase()}`}>{document.status.replaceAll('_', ' ')}</span></div>
      {document.status === 'READY' && <p className="document-help">{document.pageCount} {document.pageKind === 'TEXT_PREVIEW' ? 'text preview pages' : 'original PDF pages'} · {document.chunkCount} indexed passages{document.ocrPageCount ? ` · ${document.ocrPageCount} OCR-recognized page${document.ocrPageCount === 1 ? '' : 's'}` : ''}{document.embeddingProvider === 'mock' ? ' · Original index: development mode; collection search status is shown above' : ''}</p>}
      {document.errorMessage && <p className="document-error">{document.errorMessage}</p>}
      <div className="collection-actions"><Button variant="ghost" size="sm" disabled={document.status === 'DELETING'} onClick={() => download(document)}><Download size={14}/>Download original</Button>{document.status === 'READY' && <><Button variant="ghost" size="sm" onClick={() => setSource({ documentId: document.id, pageStart: 1 })}>View pages</Button><Button variant="ghost" size="sm" onClick={() => download(document, true)}>Download {document.pageKind === 'TEXT_PREVIEW' ? 'text preview' : 'PDF'}</Button><Button variant="ghost" size="sm" onClick={() => { setInspecting(document); setChunkPage(0); }}>Inspect text</Button></>}{['FAILED', 'OCR_REQUIRED'].includes(document.status) && <Button variant="ghost" size="sm" disabled={busy} onClick={() => retry(document)}>Retry ingestion</Button>}<Button variant="danger" size="sm" disabled={busy} aria-label={`Delete document ${document.name}`} onClick={() => setDeleting(document)}><Trash2 size={14}/>Delete</Button></div>
    </article>)}</div>
    {data && data.total > 10 && <div className="pagination"><Button variant="secondary" size="sm" disabled={page === 0} onClick={() => setPage(value => value - 1)}>Previous files</Button><span>Page {page + 1}</span><Button variant="secondary" size="sm" disabled={(page + 1) * data.size >= data.total} onClick={() => setPage(value => value + 1)}>Next files</Button></div>}
    {data && !loading && data.items.length === 0 && <p className="document-help">No documents yet. Add a file to start building this collection.</p>}
    {inspecting && <section className="text-inspector"><div className="section-heading"><h3>Extracted text: {inspecting.name}</h3><Button variant="ghost" size="icon" aria-label="Close text inspection" onClick={() => setInspecting(null)}><X size={18}/></Button></div>{chunkError ? <p role="alert" className="form-error">{chunkError} <Button variant="secondary" size="sm" onClick={() => setChunkRevision(value => value + 1)}>Retry loading passages</Button></p> : !chunks ? <p role="status">Loading extracted passages…</p> : null}{chunks?.items.map(chunk => <article key={chunk.id}><strong>{inspecting.pageKind === 'TEXT_PREVIEW' ? 'Text preview page' : 'Original PDF page'} {chunk.pageStart}{chunk.pageEnd !== chunk.pageStart ? `–${chunk.pageEnd}` : ''}</strong><p>{chunk.text}</p><small>{chunk.tokenCount} tokens · CL100K_BASE tokenizer</small></article>)}{chunks && chunks.total > chunks.size && <div className="pagination"><Button variant="secondary" size="sm" disabled={chunkPage === 0} onClick={() => setChunkPage(value => value - 1)}>Previous passages</Button><Button variant="secondary" size="sm" disabled={(chunkPage + 1) * chunks.size >= chunks.total} onClick={() => setChunkPage(value => value + 1)}>Next passages</Button></div>}</section>}
    {source && <SourceViewer key={source.documentId} source={source} onClose={() => setSource(null)}/>}
    {deleting && <dialog ref={dialog} className="document-dialog" aria-modal="true" aria-labelledby="document-delete-title" onCancel={event => { event.preventDefault(); if (!busy) setDeleting(null); }}><h2 id="document-delete-title">Delete document?</h2><p>Delete “{deleting.name}”, its stored files, and all indexed passages? This cannot be undone.</p><div className="collection-actions"><Button variant="secondary" size="sm" disabled={busy} onClick={() => setDeleting(null)}>Cancel</Button><Button variant="danger" size="md" disabled={busy} onClick={remove} loading={busy}>{busy ? 'Deleting…' : 'Delete document permanently'}</Button></div></dialog>}
  </section>;
}
