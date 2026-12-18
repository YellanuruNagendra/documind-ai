import { Button } from './ui/Button';
import { useState } from 'react';
import { ThumbsDown, ThumbsUp } from './ui/icons';
import { api } from './api';
import type { ChatMessage, Feedback } from './chatTypes';
export default function FeedbackControl({ message, onChange }: { message: ChatMessage; onChange: (feedback: Feedback | null) => void }) {
  const [rating, setRating] = useState<number | null>(message.feedback?.rating ?? null); const [reason, setReason] = useState(message.feedback?.reason || '');
  const [open, setOpen] = useState(false); const [busy, setBusy] = useState(false); const [error, setError] = useState('');
  async function save() { if (rating === null || busy) return; setBusy(true); setError(''); try { onChange(await api<Feedback>(`/api/messages/${message.id}/feedback`, { method: 'POST', body: JSON.stringify({ rating, reason }) })); setOpen(false); } catch (error) { setError(error instanceof Error ? error.message : 'Unable to save feedback.'); } finally { setBusy(false); } }
  async function remove() { setBusy(true); setError(''); try { await api(`/api/messages/${message.id}/feedback`, { method: 'DELETE' }); onChange(null); setRating(null); setReason(''); setOpen(false); } catch (error) { setError(error instanceof Error ? error.message : 'Unable to remove feedback.'); } finally { setBusy(false); } }
  return <section className="message-feedback" aria-label="Answer feedback"><div className="feedback-buttons"><span>Was this helpful?</span><Button variant="ghost" size="sm" aria-label="Helpful answer" aria-pressed={rating === 1} disabled={busy} onClick={() => { setRating(1); setOpen(true); }}><ThumbsUp size={16}/>Helpful</Button><Button variant="ghost" size="sm" aria-label="Not helpful answer" aria-pressed={rating === -1} disabled={busy} onClick={() => { setRating(-1); setOpen(true); }}><ThumbsDown size={16}/>Not helpful</Button>{message.feedback && <small role="status">Feedback saved</small>}</div>
    {open && <div className="feedback-editor"><label htmlFor={`feedback-${message.id}`}>Reason (optional)</label><textarea id={`feedback-${message.id}`} value={reason} onChange={event => setReason(event.target.value)} maxLength={1000} rows={2}/><div className="collection-actions"><Button variant="secondary" size="sm" disabled={busy} onClick={save}>Save feedback</Button>{message.feedback && <Button variant="ghost" size="sm" disabled={busy} onClick={remove}>Remove feedback</Button>}<Button variant="ghost" size="sm" disabled={busy} onClick={() => { setOpen(false); setRating(message.feedback?.rating ?? null); }}>Cancel</Button></div></div>}
    {error && <p role="alert" className="form-error">{error}</p>}
  </section>;
}
