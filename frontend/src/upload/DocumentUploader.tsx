import { useEffect, useRef, useState, type CSSProperties } from 'react';
import { api, ApiError, type UploadProgress } from '../api';
import { Button } from '../ui/Button';
import { Check, FileText, LockKeyhole, RefreshCw, Upload } from '../ui/icons';
import UploadCloud, { type CloudState } from './UploadCloud';
import './upload.css';

const MAX_MIB = 30;
const MAX_BYTES = MAX_MIB * 1024 * 1024;
interface Receipt { id: string; status: string; errorMessage?: string | null }
interface Item {
  key: string; file: File; phase: 'waiting' | 'sending' | 'accepted' | 'error';
  progress: UploadProgress | null; documentId?: string; status?: string; message?: string;
}
interface Props { collectionId: string; busy: boolean; onBusyChange: (busy: boolean) => void; onChanged: () => void; onError: (message: string) => void }
const failed = (item: Item) => item.phase === 'error' || ['FAILED', 'OCR_REQUIRED', 'REMOVED'].includes(item.status || '');
const percent = (item?: Item) => item?.progress?.total ? Math.min(100, Math.floor(item.progress.loaded / item.progress.total * 100)) : null;

export default function DocumentUploader({ collectionId, busy, onBusyChange, onChanged, onError }: Props) {
  const [items, setItems] = useState<Item[]>([]);
  const [dragging, setDragging] = useState(false);
  const [statusError, setStatusError] = useState(false);
  const [poll, setPoll] = useState(0);
  const input = useRef<HTMLInputElement>(null);
  const lock = useRef(false);
  const mounted = useRef(true);
  const active = useRef<AbortController | null>(null);
  const dragDepth = useRef(0);
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; active.current?.abort(); }; }, []);
  const update = (key: string, patch: Partial<Item>) => { if (mounted.current) setItems(previous => previous.map(item => item.key === key ? { ...item, ...patch } : item)); };
  const pending = items.filter(item => item.documentId && ['QUEUED', 'PROCESSING'].includes(item.status || ''));
  const pendingKey = pending.map(item => item.documentId).join(',');
  useEffect(() => {
    if (!pendingKey) return;
    const controller = new AbortController();
    const timer = window.setTimeout(async () => {
      let changed = false;
      try {
        await Promise.all(pending.map(async item => {
          try {
            const document = await api<Receipt>(`/api/documents/${item.documentId}`, { signal: controller.signal });
            if (!controller.signal.aborted) {
              changed ||= document.status !== item.status;
              update(item.key, { status: document.status, message: document.errorMessage || undefined });
            }
          } catch (error) {
            if (error instanceof ApiError && error.status === 404) { update(item.key, { status: 'REMOVED', message: 'This document was removed.' }); changed = true; }
            else throw error;
          }
        }));
        if (!controller.signal.aborted) setStatusError(false);
      } catch { if (!controller.signal.aborted) setStatusError(true); }
      finally {
        if (!controller.signal.aborted) { if (changed) onChanged(); setPoll(value => value + 1); }
      }
    }, 1600);
    return () => { controller.abort(); window.clearTimeout(timer); };
    // Only accepted IDs/status transitions restart polling, never individual progress events.
  }, [pendingKey, poll]);

  async function send(batch: Item[]) {
    if (lock.current || busy || batch.length === 0) return;
    lock.current = true; onBusyChange(true); onError('');
    const controller = new AbortController(); active.current = controller;
    try {
      for (const item of batch) {
        if (controller.signal.aborted) break;
        try {
          if (item.file.size > MAX_BYTES) throw new Error(`${item.file.name} exceeds the ${MAX_MIB} MiB limit.`);
          update(item.key, { phase: 'sending', progress: null, message: undefined });
          const form = new FormData(); form.append('file', item.file);
          const receipt = await api<Receipt>(`/api/collections/${collectionId}/documents`, {
            method: 'POST', body: form, signal: controller.signal,
            onUploadProgress: progress => update(item.key, { progress }),
          });
          update(item.key, { phase: 'accepted', documentId: receipt.id, status: receipt.status, message: receipt.errorMessage || undefined });
        } catch (error) {
          if (controller.signal.aborted) break;
          const message = error instanceof Error ? error.message : 'Upload failed. Check your documents before retrying.';
          update(item.key, { phase: 'error', message }); onError(message); break;
        }
      }
    } finally {
      lock.current = false; active.current = null;
      if (mounted.current) { onChanged(); onBusyChange(false); if (input.current) input.current.value = ''; }
    }
  }
  function choose(files: File[]) {
    if (lock.current || busy || files.length === 0) return;
    if (files.length > 10) { onError('Select at most 10 files at a time.'); return; }
    const batch: Item[] = files.map(file => ({ key: crypto.randomUUID(), file, phase: 'waiting', progress: null }));
    setItems(batch); setStatusError(false); void send(batch);
  }
  async function retryIngestion(item: Item) {
    if (lock.current || busy || !item.documentId) return;
    lock.current = true; onBusyChange(true); onError('');
    try {
      const receipt = await api<Receipt>(`/api/documents/${item.documentId}/retry`, { method: 'POST' });
      update(item.key, { status: receipt.status, message: undefined }); onChanged();
    } catch (error) { onError(error instanceof Error ? error.message : 'Retry failed.'); }
    finally { lock.current = false; if (mounted.current) onBusyChange(false); }
  }
  const sending = items.find(item => item.phase === 'sending');
  const allReady = items.length > 0 && items.every(item => item.status === 'READY');
  const hasFailure = items.some(failed);
  const state: CloudState = sending ? 'sending' : hasFailure ? 'error' : allReady ? 'success' : pending.length ? 'processing' : 'idle';
  const currentPercent = sending ? percent(sending) : allReady ? 100 : pending.length ? 100 : null;
  const headline = state === 'sending' ? 'A little closer to clarity.' : state === 'processing' ? 'Uploaded. Making it searchable.' : state === 'success' ? 'Your knowledge is ready.' : state === 'error' ? 'Let’s get that file back on track.' : 'Good answers start here.';
  return <div className="upload-studio" data-state={state}>
    <div className="upload-studio-header"><span className="upload-eyebrow"><Upload size={14}/>YOUR PRIVATE DROP SPACE</span><span className="upload-private"><LockKeyhole size={12}/>Only you</span></div>
    <div className="upload-studio-grid">
      <div className="upload-zone" data-dragging={dragging || undefined} aria-label="Document drop zone"
        onDragEnter={event => { event.preventDefault(); if (event.dataTransfer.types.includes('Files')) { dragDepth.current++; setDragging(true); } }}
        onDragOver={event => { event.preventDefault(); event.dataTransfer.dropEffect = busy ? 'none' : 'copy'; }}
        onDragLeave={event => { event.preventDefault(); dragDepth.current = Math.max(0, dragDepth.current - 1); if (!dragDepth.current) setDragging(false); }}
        onDrop={event => { event.preventDefault(); dragDepth.current = 0; setDragging(false); choose(Array.from(event.dataTransfer.files)); }}>
        <span className="upload-zone-caption">{dragging ? 'A perfect place to drop it.' : 'Files in. Possibilities out.'}</span>
        <div className="upload-cloud-stage"><span className="upload-mesh"/><UploadCloud state={state} progress={currentPercent}/>
          <span className="upload-flying-file" data-active={!!sending} style={{ '--flight': (currentPercent ?? 0) / 100 } as CSSProperties}><FileText size={24}/><small>{sending?.file.name.split('.').pop()?.toUpperCase() || 'PDF'}</small></span>
        </div>
        <h3>{headline}</h3><p>{dragging ? 'Release to upload to this collection.' : 'Drop PDF, DOCX, or UTF-8 TXT files here.'}</p>
        <input ref={input} type="file" multiple accept=".pdf,.docx,.txt" aria-label="Choose documents" hidden onChange={event => choose(Array.from(event.target.files || []))}/>
        <Button variant="primary" size="md" disabled={busy} loading={!!sending} onClick={() => input.current?.click()}><Upload size={16}/>{sending ? 'Uploading…' : 'Choose files'}</Button>
        <small>{MAX_MIB} MiB per file · Up to 10 uploads per minute · 200 files per collection</small>
        <div className="upload-file-types" aria-hidden="true"><span>PDF</span><span>DOCX</span><span>TXT</span></div>
      </div>
      <aside className="upload-transfer-panel" aria-label="Current uploads"><div className="upload-transfer-heading"><strong>{items.length ? 'Your transfers' : 'Made for your documents'}</strong><small>{items.length ? `${items.filter(item => item.phase === 'accepted').length} of ${items.length} uploaded` : 'A little room for big ideas'}</small></div>
        {items.length === 0 ? <div className="upload-welcome"><div className="upload-paper-stack" aria-hidden="true"><FileText size={30}/><FileText size={30}/><FileText size={30}/></div><h4>From scattered files<br/>to connected knowledge.</h4><p>Your files stay in this private collection. Every answer leads back to its source.</p><span><Check size={14}/>PDF, DOCX & TXT</span><span><Check size={14}/>Scanned PDFs with local OCR</span><span><Check size={14}/>Original pages, traceable answers</span></div>
        : <ul className="upload-transfer-list">{items.map(item => {
          const value = percent(item);
          const label = item.phase === 'waiting' ? 'Waiting' : item.phase === 'sending' ? value === null ? 'Sending…' : `${value}% sent` : item.phase === 'error' ? 'Upload interrupted' : item.status === 'READY' ? 'Ready to ask' : item.status === 'OCR_REQUIRED' ? 'OCR needs attention' : item.status === 'FAILED' ? 'Processing failed' : item.status === 'REMOVED' ? 'Removed' : item.status === 'PROCESSING' ? 'Processing document…' : 'Uploaded · queued';
          return <li key={item.key} data-transfer-state={failed(item) ? 'error' : item.status === 'READY' ? 'ready' : item.phase}>
            <span className="transfer-file-icon"><FileText size={20}/><small>{item.file.name.split('.').pop()?.toUpperCase()}</small></span>
            <div className="transfer-file-detail"><strong title={item.file.name}>{item.file.name}</strong><small>{(item.file.size / 1024 / 1024).toFixed(2)} MiB · <span role="status">{label}</span></small>
              {item.phase === 'sending' && <progress max={100} value={value ?? undefined} aria-label={`Upload progress for ${item.file.name}`}/>}
              {item.message && <p>{item.message}</p>}
            </div>
            {item.status === 'READY' && <Check className="transfer-ready" size={18}/>}
            {item.phase === 'error' && <Button variant="secondary" size="sm" disabled={busy} aria-label={`Retry upload ${item.file.name}`} onClick={() => void send(items.filter(value => value.phase === 'error' || value.phase === 'waiting'))}><RefreshCw size={13}/>Retry</Button>}
            {['FAILED', 'OCR_REQUIRED'].includes(item.status || '') && <Button variant="secondary" size="sm" disabled={busy} aria-label={`Retry ingestion ${item.file.name}`} onClick={() => void retryIngestion(item)}><RefreshCw size={13}/>Retry</Button>}
          </li>;
        })}</ul>}
        <div className="upload-transfer-footer"><LockKeyhole size={14}/><span>Byte progress tracks transfer.<br/>Ready means indexing has finished.</span></div>
        {statusError && <p className="document-help" role="status">Processing status unavailable. <Button variant="ghost" size="sm" onClick={() => { setPoll(value => value + 1); setStatusError(false); }}>Check status</Button></p>}
      </aside>
    </div>
  </div>;
}
