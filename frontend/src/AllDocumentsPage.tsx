import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from './api';
import { Button, LinkButton } from './ui/Button';
import { Download, FileText, Folder, RefreshCw, Search } from './ui/icons';
import SourceViewer, { type SourceTarget } from './SourceViewer';

interface Document {
  id: string; collectionId: string; name: string; size: number; status: string;
  pageCount: number | null; chunkCount: number; errorMessage: string | null; createdAt: string;
}
interface LibraryPage { items: { document: Document; collectionName: string }[]; page: number; size: number; total: number }
const statuses = ['ALL', 'QUEUED', 'PROCESSING', 'READY', 'FAILED', 'OCR_REQUIRED', 'DELETING'];
const pending = (status: string) => ['QUEUED', 'PROCESSING', 'DELETING'].includes(status);

export default function AllDocumentsPage() {
  const [query, setQuery] = useState(''); const [status, setStatus] = useState('ALL');
  const [page, setPage] = useState(0); const [revision, setRevision] = useState(0);
  const [data, setData] = useState<LibraryPage | null>(null);
  const [loading, setLoading] = useState(true); const [error, setError] = useState('');
  const [source, setSource] = useState<SourceTarget | null>(null);
  useEffect(() => {
    const controller = new AbortController(); let timer: number;
    setLoading(true); setError(''); setData(null);
    async function load() {
      try {
        const params = new URLSearchParams({ q: query, status, page: String(page), size: '20' });
        const result = await api<LibraryPage>(`/api/documents?${params}`, { signal: controller.signal });
        if (controller.signal.aborted) return;
        if (page > 0 && result.items.length === 0) { setPage(value => value - 1); return; }
        setData(result);
        if (result.items.some(item => pending(item.document.status)) || pending(status)) timer = window.setTimeout(load, 2000);
      } catch (error) {
        if (!controller.signal.aborted) setError(error instanceof Error ? error.message : 'Unable to load documents.');
      } finally { if (!controller.signal.aborted) setLoading(false); }
    }
    timer = window.setTimeout(load, 250);
    return () => { controller.abort(); window.clearTimeout(timer); };
  }, [query, status, page, revision]);
  useEffect(() => {
    const changed = () => setRevision(value => value + 1);
    window.addEventListener('documentschanged', changed);
    return () => window.removeEventListener('documentschanged', changed);
  }, []);
  async function download(document: Document) {
    setError('');
    try {
      const blob = await api<Blob>(`/api/documents/${document.id}/file`, {}, 'blob');
      const url = URL.createObjectURL(blob); const anchor = window.document.createElement('a');
      anchor.href = url; anchor.download = document.name; anchor.click();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (error) { setError(error instanceof Error ? error.message : 'Unable to download the document.'); }
  }
  const filtered = query.trim() !== '' || status !== 'ALL';
  return <section className="all-documents" aria-label="All documents">
    <header className="internal-screen-header"><span className="screen-eyebrow"><FileText size={13}/>YOUR KNOWLEDGE LIBRARY</span>
      <h1>All documents</h1><p>Find a file across all your collections, then open its source or collection.</p></header>
    <div className="document-panel">
      <div className="section-heading"><p aria-live="polite">{data ? `${data.total} ${filtered ? 'matching ' : ''}${data.total === 1 ? 'document' : 'documents'}` : 'Your document library'}</p>
        <Button variant="ghost" size="sm" aria-label="Refresh all documents" onClick={() => setRevision(value => value + 1)}><RefreshCw size={16}/>Refresh</Button></div>
      <div className="document-filters">
        <div className="page-search"><label htmlFor="all-document-search"><Search size={18}/><span>Search filenames</span></label>
          <input id="all-document-search" type="search" maxLength={255} value={query} placeholder="Search across all collections…" onChange={event => { setQuery(event.target.value); setPage(0); }}/>
          <small>All collections</small></div>
        <label className="status-filter">Processing status<select aria-label="Processing status" value={status} onChange={event => { setStatus(event.target.value); setPage(0); }}>
          {statuses.map(value => <option key={value} value={value}>{value === 'ALL' ? 'All statuses' : value.replaceAll('_', ' ')}</option>)}
        </select></label>
      </div>
      {loading && <p role="status">Loading documents…</p>}
      {error && <p role="alert" className="form-error">{error} <Button variant="ghost" size="sm" onClick={() => setRevision(value => value + 1)}>Retry loading documents</Button></p>}
      {!loading && data?.items.length === 0 && <div className="document-help"><p>{filtered ? 'No documents match your search and status filter.' : 'No documents yet. Upload a file to any collection to see it here.'}</p>
        {filtered ? <Button variant="secondary" size="sm" onClick={() => { setQuery(''); setStatus('ALL'); setPage(0); }}>Clear filters</Button> : <LinkButton to="/collections" size="sm">Open collections</LinkButton>}</div>}
      <div className="document-list">{data?.items.map(({ document, collectionName }) => <article key={document.id}>
        <div className="document-title"><FileText size={23}/><div><h2 className="library-document-name">{document.name}</h2><small>{(document.size / 1024).toFixed(1)} KiB · {new Date(document.createdAt).toLocaleDateString()}</small></div>
          <span className={`document-status status-${document.status.toLowerCase()}`}>{document.status.replaceAll('_', ' ')}</span></div>
        <p className="document-help"><Link to={`/collections/${document.collectionId}`} className="document-collection-link"><Folder size={14}/>{collectionName}</Link></p>
        {document.status === 'READY' && <p className="document-help">{document.pageCount} pages · {document.chunkCount} indexed passages</p>}
        {document.errorMessage && <p className="document-error">{document.errorMessage}</p>}
        <div className="collection-actions"><LinkButton variant="ghost" size="sm" to={`/collections/${document.collectionId}`}>Open collection</LinkButton>
          {document.status === 'READY' && <Button variant="ghost" size="sm" onClick={() => setSource({ documentId: document.id, pageStart: 1 })}>View pages</Button>}
          <Button variant="ghost" size="sm" disabled={document.status === 'DELETING'} onClick={() => download(document)}><Download size={14}/>Download original</Button></div>
      </article>)}</div>
      {data && data.total > data.size && <nav className="pagination" aria-label="Document pages">
        <Button variant="secondary" size="sm" disabled={page === 0} onClick={() => setPage(value => value - 1)}>Previous documents</Button>
        <span>Page {page + 1} of {Math.ceil(data.total / data.size)}</span>
        <Button variant="secondary" size="sm" disabled={(page + 1) * data.size >= data.total} onClick={() => setPage(value => value + 1)}>Next documents</Button>
      </nav>}
    </div>
    {source && <SourceViewer key={source.documentId} source={source} onClose={() => setSource(null)}/>}
  </section>;
}
