import Brand from './ui/Brand';
import { Button, LinkButton } from './ui/Button';
import { useState } from 'react';
import { ArrowRight, ArrowUpRight, BookOpen, Check, FileText, FolderOpen, MessageSquare, Search, ShieldCheck, Sparkles, Upload } from './ui/icons';
import { demoAuthenticate } from './api';
import './landing.css';

const GITHUB_URL = 'https://github.com/YellanuruNagendra/documind-ai';

const FEATURES = [
  { icon: <FolderOpen size={22}/>, title: 'Private collections', text: 'Every user gets isolated collections. Documents, chats and feedback are visible only to their owner.' },
  { icon: <FileText size={22}/>, title: 'PDF, DOCX, TXT + OCR', text: 'Upload up to 30 MiB per file. Scanned PDF pages are recognized locally with Tesseract and keep their original page numbers.' },
  { icon: <Search size={22}/>, title: 'Hybrid retrieval', text: 'Exact pgvector search combined with true BM25 keyword scoring and reciprocal-rank fusion, with optional reranking.' },
  { icon: <ShieldCheck size={22}/>, title: 'Answers with sources', text: 'Every generated claim carries a validated exact quote. A separate grounding check runs first — weak evidence means an honest “I don’t know”.' },
  { icon: <MessageSquare size={22}/>, title: 'Saved conversations', text: 'Private chat history with grounded follow-ups, feedback, and automatic redaction if a cited source is deleted.' },
  { icon: <BookOpen size={22}/>, title: 'Source viewer', text: 'Open the exact cited page, navigate the document, download the original, or inspect the extracted text.' },
];

export default function LandingPage() {
  const [demoBusy, setDemoBusy] = useState(false);
  const [demoError, setDemoError] = useState('');
  async function exploreDemo() {
    setDemoError(''); setDemoBusy(true);
    try { await demoAuthenticate(); }
    catch (error) {
      const message = error instanceof Error ? error.message : '';
      setDemoError(message.includes('demo workspace is not configured') || /service unavailable|503/i.test(message)
        ? 'The live demo is being prepared. Please create your own free account to explore DocuMind.'
        : message || 'Unable to open the demo right now. Please try again shortly.');
    } finally { setDemoBusy(false); }
  }
  return <main className="landing ui-root">
    <header className="landing-header">
      <Brand/>
      <nav className="landing-nav" aria-label="Landing page">
        <a href="#features">Features</a>
        <a href="#how">How it works</a>
        <a href="#screenshots">Screenshots</a>
        <a href={GITHUB_URL} target="_blank" rel="noreferrer">GitHub <ArrowUpRight size={14}/></a>
      </nav>
      <div className="landing-header-actions">
        <LinkButton variant="ghost" size="md" to="/login">Sign in</LinkButton>
        <LinkButton variant="primary" size="md" to="/register">Create free account</LinkButton>
      </div>
    </header>

    <section className="landing-hero">
      <div className="landing-hero-copy">
        <span className="landing-eyebrow"><Sparkles size={14}/>PRIVATE DOCUMENT INTELLIGENCE</span>
        <h1>Every document.<br/><span>One clear answer.</span></h1>
        <p>Upload your files, ask questions in plain language, and see the exact sources behind every answer. DocuMind validates citations against your documents — and abstains instead of guessing.</p>
        <div className="landing-cta-row">
          <LinkButton variant="primary" size="lg" to="/register">Create free account<ArrowRight size={17}/></LinkButton>
          <Button variant="secondary" size="lg" onClick={exploreDemo} disabled={demoBusy} loading={demoBusy}>{demoBusy ? 'Opening demo…' : 'Explore read-only demo'}</Button>
        </div>
        {demoError && <p className="form-error landing-demo-error" role="alert">{demoError}</p>}
        <ul className="landing-checks">
          <li><Check size={15}/>No credit card needed</li>
          <li><Check size={15}/>PDF · DOCX · TXT</li>
          <li><Check size={15}/>Cited pages, verified quotes</li>
        </ul>
      </div>
      <figure className="landing-hero-shot">
        <img src="/demo/workspace-dashboard.webp" alt="DocuMind AI dashboard showing private collections, recent conversations and service status" width="1440" height="1817"/>
        <figcaption>Your private workspace — collections, conversations and grounded answers in one place.</figcaption>
      </figure>
    </section>

    <section className="landing-section" id="features" aria-labelledby="features-title">
      <h2 id="features-title">Built for answers you can check</h2>
      <p className="landing-section-intro">A full-stack RAG application with strict ownership, citation validation and a second model grounding check before any answer is returned.</p>
      <div className="landing-features">
        {FEATURES.map(feature => <article key={feature.title} className="landing-feature">
          <span className="landing-feature-icon" aria-hidden="true">{feature.icon}</span>
          <h3>{feature.title}</h3><p>{feature.text}</p>
        </article>)}
      </div>
    </section>

    <section className="landing-section" id="how" aria-labelledby="how-title">
      <h2 id="how-title">How it works</h2>
      <div className="landing-steps">
        <article><span>1</span><Upload size={20}/><h3>Upload</h3><p>Create a private collection and drop in PDF, DOCX or TXT files. Indexing runs in the background with real progress.</p></article>
        <article><span>2</span><Search size={20}/><h3>Ask</h3><p>Ask a question or chat in the collection. Retrieval scores your documents privately, per collection.</p></article>
        <article><span>3</span><ShieldCheck size={20}/><h3>Verify</h3><p>Open every cited page, read the supporting passage, and download the source. No quote, no claim.</p></article>
      </div>
    </section>

    <section className="landing-section" id="screenshots" aria-labelledby="shots-title">
      <h2 id="shots-title">See it in the workspace</h2>
      <div className="landing-shots">
        <figure><img src="/demo/collection-workspace.webp" alt="Collection workspace with upload studio and document list" loading="lazy" width="1440" height="2678"/><figcaption>Collection workspace &amp; upload studio</figcaption></figure>
        <figure><img src="/demo/grounded-chat.webp" alt="Grounded chat answer with expandable citations" loading="lazy" width="1440" height="1200"/><figcaption>Grounded chat with citations</figcaption></figure>
        <figure><img src="/demo/source-viewer.webp" alt="Source viewer showing a rendered PDF page beside the cited excerpt" loading="lazy" width="1440" height="1282"/><figcaption>Source viewer — the exact page</figcaption></figure>
      </div>
    </section>

    <section className="landing-final">
      <h2>Search less. Understand more.</h2>
      <p>Create your private workspace in seconds, or open the read-only demo to look around first.</p>
      <div className="landing-cta-row landing-final-actions">
        <LinkButton variant="primary" size="lg" to="/register">Create free account<ArrowRight size={17}/></LinkButton>
        <Button variant="secondary" size="lg" onClick={exploreDemo} disabled={demoBusy} loading={demoBusy}>Explore demo</Button>
      </div>
    </section>

    <footer className="landing-footer">
      <span>DocuMind AI · Private by design. Grounded by default.</span>
      <span>React · Spring Boot · PostgreSQL + pgvector · Gemini/OpenRouter/Groq</span>
      <a href={GITHUB_URL} target="_blank" rel="noreferrer">Source code <ArrowUpRight size={14}/></a>
    </footer>
  </main>;
}
