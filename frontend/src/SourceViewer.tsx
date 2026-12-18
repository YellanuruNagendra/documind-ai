import { Button } from './ui/Button';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { ChevronLeft, ChevronRight, Download, X } from './ui/icons';
import { api } from './api';
interface Page { documentId: string; name: string; page: number; pageCount: number; pageKind: string; text: string; textTruncated: boolean; textSource?: string; ocrConfidence?: number | null }
export interface SourceTarget { documentId: string; pageStart: number; excerpt?: string }
export default function SourceViewer({ source, onClose }: { source: SourceTarget; onClose: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const close = useRef(onClose); close.current = onClose;
  const [page, setPage] = useState(source.pageStart); const [jump, setJump] = useState(String(source.pageStart));
  const [data, setData] = useState<Page | null>(null); const [image, setImage] = useState(''); const [error, setError] = useState(''); const [revision, setRevision] = useState(0);
  useEffect(() => {
    const previous = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    dialog.current?.showModal(); const changed = () => close.current(); window.addEventListener('documentschanged', changed);
    return () => { window.removeEventListener('documentschanged', changed); if (previous?.isConnected) previous.focus(); };
  }, []);
  useEffect(() => {
    const controller = new AbortController(); let objectUrl = ''; setData(null); setImage(''); setError(''); setJump(String(page));
    Promise.all([api<Page>(`/api/documents/${source.documentId}/pages/${page}`, { signal: controller.signal }), api<Blob>(`/api/documents/${source.documentId}/pages/${page}/image`, { signal: controller.signal }, 'blob')])
      .then(([details, blob]) => { if (controller.signal.aborted) return; objectUrl = URL.createObjectURL(blob); setData(details); setImage(objectUrl); })
      .catch(error => { if (!controller.signal.aborted) setError(error.message || 'Unable to open this source.'); });
    return () => { controller.abort(); if (objectUrl) URL.revokeObjectURL(objectUrl); };
  }, [source.documentId, page, revision]);
  async function download() {
    try { const blob = await api<Blob>(`/api/documents/${source.documentId}/file?preview=true`, {}, 'blob'); const url = URL.createObjectURL(blob); const anchor = document.createElement('a'); anchor.href = url; anchor.download = data?.pageKind === 'TEXT_PREVIEW' ? `${data.name}.preview.pdf` : data?.name || 'source.pdf'; anchor.click(); window.setTimeout(() => URL.revokeObjectURL(url), 1000); }
    catch (error) { setError(error instanceof Error ? error.message : 'Unable to download source.'); }
  }
  function go(event: FormEvent) { event.preventDefault(); const value = Number(jump); if (data && Number.isInteger(value) && value >= 1 && value <= data.pageCount) setPage(value); }
  return <dialog ref={dialog} className="source-viewer" aria-labelledby="source-viewer-title" onCancel={event => { event.preventDefault(); onClose(); }}>
    <header className="section-heading"><div><h2 id="source-viewer-title">Source viewer</h2><p>{data?.name || 'Document source'}</p></div><Button variant="secondary" size="icon" aria-label="Close source viewer" onClick={onClose}><X size={18}/></Button></header>
    {source.excerpt && <blockquote className="viewer-citation"><strong>Cited passage</strong><p>{source.excerpt}</p></blockquote>}
    {error ? <p role="alert" className="form-error">{error} <Button variant="ghost" size="sm" onClick={() => setRevision(value => value + 1)}>Retry source</Button></p> : !data ? <p role="status">Loading source page…</p> : <>
      <div className="source-navigation"><Button variant="secondary" size="sm" disabled={page <= 1} onClick={() => setPage(value => value - 1)} aria-label="Previous source page"><ChevronLeft size={16}/>Previous</Button>
        <form onSubmit={go}><label htmlFor="source-page">{data.pageKind === 'TEXT_PREVIEW' ? 'Text preview page' : 'Original PDF page'}</label><input id="source-page" type="number" min={1} max={data.pageCount} value={jump} onChange={event => setJump(event.target.value)} required/><span>of {data.pageCount}</span><Button variant="secondary" size="sm" >Go</Button></form>
        <Button variant="secondary" size="sm" disabled={page >= data.pageCount} onClick={() => setPage(value => value + 1)} aria-label="Next source page">Next<ChevronRight size={16}/></Button></div>
      <div className="source-page-image"><img src={image} alt={`${data.pageKind === 'TEXT_PREVIEW' ? 'Text preview' : 'Original PDF'} page ${page} of ${data.pageCount}`}/></div>
      <>{data.textSource === 'OCR' && <p className="document-help" role="note">OCR-recognized text may contain errors. Verify quotations against the original page image.</p>}<details className="source-page-text"><summary>Read page text</summary><p>{data.text || 'No text could be extracted from this page.'}</p>{data.textTruncated && <small>Page text is limited to 20,000 characters. Download the source for the complete page.</small>}</details></>
      <Button variant="secondary" size="sm" onClick={download}><Download size={16}/>Download source</Button>
    </>}
  </dialog>;
}
