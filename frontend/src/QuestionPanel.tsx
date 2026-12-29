import DevelopmentNote from './ui/DevelopmentNote';
import AnswerProviderNote from './ui/AnswerProviderNote';
import { Button } from './ui/Button';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Download, MessageSquare, Send, ShieldCheck } from './ui/icons';
import { api } from './api';
import SourceViewer, { type SourceTarget } from './SourceViewer';
interface Citation { number: number; sourceId: string; documentId: string; documentName: string; chunkId: string; pageStart: number; pageEnd: number; pageKind: 'ORIGINAL_PDF' | 'TEXT_PREVIEW'; excerpt: string; similarity: number }
interface Answer { status: 'ANSWERED' | 'ABSTAINED'; answer: string; citations: Citation[]; reason?: string; developmentMode: boolean; llmProvider?: string; llmModel?: string; embeddingProvider?: string }
export default function QuestionPanel({ collectionId }: { collectionId: string }) {
  const [question, setQuestion] = useState(''); const [answer, setAnswer] = useState<Answer | null>(null);
  const [source, setSource] = useState<SourceTarget | null>(null); const [busy, setBusy] = useState(false); const [error, setError] = useState('');
  const active = useRef<AbortController | null>(null);
  const questionInput = useRef<HTMLTextAreaElement>(null);
  const [examples, setExamples] = useState<string[]>([]); const [exampleRevision, setExampleRevision] = useState(0);
  useEffect(() => {
    const controller = new AbortController(); setExamples([]);
    api<{ questions: string[] }>(`/api/collections/${collectionId}/questions/examples`, { signal: controller.signal })
      .then(value => { if (!controller.signal.aborted) setExamples(value.questions); })
      .catch(() => { /* Asking remains available when suggestions cannot be loaded. */ });
    return () => controller.abort();
  }, [collectionId, exampleRevision]);
  useEffect(() => {
    const changed = (event: Event) => {
      if ((event as CustomEvent<{ collectionId: string }>).detail?.collectionId !== collectionId) return;
      active.current?.abort(); active.current = null; setAnswer(null); setError(''); setBusy(false);
      setExampleRevision(value => value + 1);
    };
    window.addEventListener('documentschanged', changed);
    return () => { active.current?.abort(); window.removeEventListener('documentschanged', changed); };
  }, [collectionId]);
  async function ask(event: FormEvent) {
    event.preventDefault(); if (busy || !question.trim()) return;
    setBusy(true); setError(''); setAnswer(null);
    const controller = new AbortController(); active.current = controller;
    const timeout = window.setTimeout(() => { if (active.current === controller) { setError('The request timed out. Please try again.'); controller.abort(); } }, 180000);
    try {
      const result = await api<Answer>(`/api/collections/${collectionId}/questions`, { method: 'POST', body: JSON.stringify({ question }), signal: controller.signal });
      if (active.current === controller && !controller.signal.aborted) setAnswer(result);
    } catch (error) {
      if (active.current === controller && !controller.signal.aborted) setError(error instanceof Error ? error.message : 'Unable to answer right now.');
    } finally {
      window.clearTimeout(timeout); if (active.current === controller) { active.current = null; setBusy(false); }
    }
  }
  async function download(citation: Citation) {
    setError('');
    try {
      const blob = await api<Blob>(`/api/documents/${citation.documentId}/file?preview=true`, {}, 'blob');
      const url = URL.createObjectURL(blob); const anchor = document.createElement('a'); anchor.href = url;
      anchor.download = citation.pageKind === 'ORIGINAL_PDF' ? citation.documentName : `${citation.documentName}.preview.pdf`;
      anchor.click(); window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (error) { setError(error instanceof Error ? error.message : 'The source is unavailable. It may have been deleted.'); }
  }
  return <section className="question-panel" aria-labelledby="question-title"><div className="section-heading question-banner"><h2 id="question-title"><MessageSquare size={20}/>Ask this collection</h2><span className="pill">Sources included</span></div>
    <p className="document-help">Ask about your uploaded documents. Answers use document evidence and show supporting passages with sources. Each question is independent. Use Conversations to save questions and follow-ups.</p>
    <form onSubmit={ask}><label htmlFor={"question-"+collectionId}>Question</label><textarea ref={questionInput} id={"question-"+collectionId} required maxLength={2000} rows={3} value={question} onChange={event => setQuestion(event.target.value)} placeholder="What would you like to find in these documents?" disabled={busy}/><Button variant="primary" size="md" disabled={busy || !question.trim()} loading={busy}><Send size={15}/>{busy ? 'Finding evidence…' : 'Ask question'}</Button></form>
    {examples.length > 0 && <div className="question-examples" role="group" aria-label="Example questions"><span>Try a question</span><div>{examples.map(example => <Button key={example} type="button" variant="secondary" size="sm" disabled={busy} onClick={() => { setQuestion(example); setAnswer(null); setError(''); questionInput.current?.focus(); }}>{example}</Button>)}</div><small>Choose an example to fill the box, then select Ask question.</small></div>}
    {busy && <p className="document-help" role="status">Searching your collection and checking sources…</p>}
    {error && <p className="form-error" role="alert">{error}</p>}
    {answer && <div className="grounded-answer" aria-label="Document answer"><div className="answer-label"><ShieldCheck size={16}/>{answer.status === 'ANSWERED' ? 'Answer from your documents' : 'Insufficient evidence'}</div><p className="answer-text">{answer.answer}</p>
      {answer.citations.length > 0 && <section aria-label="Validated sources" className="answer-sources"><h3>Sources</h3>{answer.citations.map(citation => <article key={citation.number}><div><strong>[{citation.number}] {citation.documentName}</strong><span>{citation.pageKind === 'TEXT_PREVIEW' ? 'Text preview page' : 'Original PDF page'} {citation.pageStart}{citation.pageEnd !== citation.pageStart ? `–${citation.pageEnd}` : ''}</span></div><details className="citation-excerpt" open><summary>Supporting passage</summary><blockquote>{citation.excerpt}</blockquote></details><Button variant="ghost" size="sm" onClick={() => setSource({ documentId: citation.documentId, pageStart: citation.pageStart, excerpt: citation.excerpt })}>Open cited page</Button><Button variant="ghost" size="sm" onClick={() => download(citation)}><Download size={14}/>Download source</Button></article>)}</section>}
      <AnswerProviderNote answer={answer}/>
      <DevelopmentNote mode={answer}/>
    </div>}
    {source && <SourceViewer key={`${source.documentId}-${source.pageStart}`} source={source} onClose={() => setSource(null)}/>}
  </section>;
}
