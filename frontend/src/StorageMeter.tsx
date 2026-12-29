import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from './api';
import { Button } from './ui/Button';
import { Database, RefreshCw } from './ui/icons';

interface Usage { available: boolean; usedBytes: number | null; limitBytes: number | null; ownBytes: number | null }
function bytes(value: number) {
  if (value === 0) return '0 MiB';
  const unit = value >= 1048576 ? ['MiB', 1048576] as const : value >= 1024 ? ['KiB', 1024] as const : ['B', 1] as const;
  return `${(value / unit[1]).toLocaleString(undefined, { maximumFractionDigits: 1 })} ${unit[0]}`;
}
export default function StorageMeter() {
  const [usage, setUsage] = useState<Usage | null>(null); const [error, setError] = useState(false);
  const [loading, setLoading] = useState(true); const [revision, setRevision] = useState(0);
  useEffect(() => {
    const controller = new AbortController(); setLoading(true); setError(false);
    api<Usage>('/api/storage', { signal: controller.signal })
      .then(value => { if (!controller.signal.aborted) setUsage(value); })
      .catch(() => { if (!controller.signal.aborted) { setUsage(null); setError(true); } })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [revision]);
  useEffect(() => {
    const refresh = () => setRevision(value => value + 1);
    window.addEventListener('documentschanged', refresh); window.addEventListener('focus', refresh);
    return () => { window.removeEventListener('documentschanged', refresh); window.removeEventListener('focus', refresh); };
  }, []);
  const available = usage?.available && usage.usedBytes !== null && usage.limitBytes !== null && usage.limitBytes > 0;
  const nearFull = available && usage.usedBytes! / usage.limitBytes! >= 0.8;
  return <section className="storage-meter" aria-labelledby="storage-title" data-warning={nearFull || undefined}>
    <div className="section-heading"><h2 id="storage-title"><Database size={18}/>Document storage</h2>
      <Button variant="ghost" size="sm" disabled={loading} onClick={() => setRevision(value => value + 1)} aria-label="Refresh storage usage"><RefreshCw size={14}/>Refresh</Button></div>
    {error ? <p role="alert" className="document-error">Storage usage could not be loaded. Use Refresh to try again.</p> : available ? <>
      <p className="storage-amount" aria-live="polite">Storage used: <strong>{bytes(usage.usedBytes!)} / {bytes(usage.limitBytes!)}</strong></p>
      <progress aria-label="Shared document storage used" aria-valuetext={`${bytes(usage.usedBytes!)} used of ${bytes(usage.limitBytes!)}`} max={usage.limitBytes!} value={Math.min(usage.usedBytes!, usage.limitBytes!)}/>
      <div className="storage-details"><span>Originals and previews · shared app capacity</span><span>Your files: {bytes(usage.ownBytes ?? 0)}</span></div>
      {nearFull && <p role="status" className="storage-warning">{usage.usedBytes! >= usage.limitBytes! ? 'Shared file storage is full.' : 'Shared file storage is nearly full.'} Remove unused documents to free space before uploading.</p>}
      <Link to="/documents" className="storage-manage">Manage your documents</Link>
    </> : <p role="status" className="document-help">{loading ? 'Loading storage usage…' : 'Storage usage is not available on this deployment.'}</p>}
  </section>;
}
