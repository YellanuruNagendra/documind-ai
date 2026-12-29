import Brand from './ui/Brand';
import { Button } from './ui/Button';
import { useEffect, useState, type FormEvent } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { ArrowRight, BookOpen, Check, Eye, EyeOff, FileCheck2, LockKeyhole, Mail, ShieldCheck, Sparkles, UserRound } from './ui/icons';
import './auth.css';
import { authenticate } from './api';
/** Only protected same-origin workspace routes (with optional query) are valid post-login destinations. */
export function safeReturnPath(value: unknown): string {
  return typeof value === 'string' && /^\/(collections(?:\/[^/]+)?|chats(?:\/[^/]+)?|settings)?(?:\?[^#]*)?$/.test(value) ? value : '/';
}
export default function AuthPage({ mode }: { mode: 'login' | 'register' }) {
  const registering = mode === 'register';
  const [email, setEmail] = useState(''); const [password, setPassword] = useState(''); const [name, setName] = useState('');
  const [busy, setBusy] = useState(false); const [error, setError] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const navigate = useNavigate(); const location = useLocation();
  useEffect(() => { setShowPassword(false); }, [mode]);
  async function submit(event: FormEvent) {
    event.preventDefault(); setError('');
    if (new TextEncoder().encode(password).length > 72) { setError('Use a password of at most 72 UTF-8 bytes.'); return; }
    setBusy(true);
    try {
      await authenticate(mode, { email, password, ...(registering ? { displayName: name } : {}) });
      setPassword('');
      navigate(safeReturnPath(location.state?.from), { replace: true });
    } catch (error) { setError(error instanceof Error ? error.message : 'Unable to sign in.'); }
    finally { setBusy(false); }
  }
  return <main className="auth-page auth-scene ui-root">
    <div className="auth-ambient auth-ambient-violet" aria-hidden="true"/>
    <div className="auth-ambient auth-ambient-blue" aria-hidden="true"/>
    <div className="auth-layout">
      <section className="auth-story" aria-label="About your DocuMind workspace">
        <Brand className="auth-brand"/>
        <div className="auth-story-copy">
          <span className="auth-eyebrow"><span className="auth-status-light"/>PRIVATE DOCUMENT INTELLIGENCE</span>
          <h2>Every document.<br/><span>One clear answer.</span></h2>
          <p>Upload your files, ask questions in plain language, and see the exact sources behind every answer.</p>
        </div>
        <div className="auth-artwork">
          <img className="auth-hero-visual" src="/images/knowledge-folder.webp" alt="" aria-hidden="true"/>
          <div className="auth-evidence-badge"><span><FileCheck2 size={19}/></span><div>Answers with a source.<small>Every claim traceable to your files.</small></div><Check size={16}/></div>
        </div>
        <div className="auth-story-footer"><span className="auth-file-types"><span>PDF</span><span>DOCX</span><span>TXT</span></span><span>Private workspace · Source-backed answers</span></div>
      </section>
      <section className="auth-form-pane" aria-labelledby="auth-title">
        <div className="auth-form-content">
          <div className="auth-form-emblem" aria-hidden="true"><Sparkles size={24}/></div>
          <p className="auth-form-kicker">{registering ? 'START YOUR PRIVATE WORKSPACE' : 'YOUR DOCUMENTS ARE WAITING'}</p>
          <h1 id="auth-title">{registering ? 'Create your private workspace.' : 'Welcome back.'}</h1>
          <p className="auth-form-intro">{registering ? 'Set up a private space for your documents in seconds.' : 'Sign in to search, ask, and chat with your documents.'}</p>
          <form onSubmit={submit} key={mode} aria-busy={busy}>
            {registering && <div className="auth-field"><label htmlFor="auth-name">Display name</label><div className="auth-input-wrap"><UserRound size={18} aria-hidden="true"/><input id="auth-name" required maxLength={80} autoComplete="name" placeholder="What should we call you?" value={name} onChange={e=>setName(e.target.value)}/></div></div>}
            <div className="auth-field"><label htmlFor="auth-email">Email address</label><div className="auth-input-wrap"><Mail size={18} aria-hidden="true"/><input id="auth-email" required type="email" maxLength={254} autoComplete="email" placeholder="you@example.com" value={email} onChange={e=>setEmail(e.target.value)}/></div></div>
            <div className="auth-field"><label htmlFor="auth-password">Password</label><div className="auth-input-wrap"><LockKeyhole size={18} aria-hidden="true"/><input id="auth-password" required type={showPassword ? 'text' : 'password'} minLength={registering ? 12 : 1} maxLength={72} autoComplete={registering ? 'new-password' : 'current-password'} placeholder={registering ? 'Create a strong password' : 'Enter your password'} aria-describedby={registering ? 'auth-password-hint' : undefined} value={password} onChange={e=>setPassword(e.target.value)}/><Button variant="ghost" size="icon" className="auth-password-toggle" type="button" aria-label={showPassword ? 'Hide password' : 'Show password'} aria-pressed={showPassword} disabled={busy} onClick={()=>setShowPassword(!showPassword)}>{showPassword ? <EyeOff size={18}/> : <Eye size={18}/>}</Button></div></div>
            {registering && <small id="auth-password-hint" className="auth-password-hint">Use at least 12 characters and at most 72 UTF-8 bytes.</small>}
            {error && <p className="form-error auth-form-error" role="alert">{error}</p>}
            <Button variant="primary" size="lg" className="auth-submit" type="submit" disabled={busy} loading={busy}>{busy ? 'Please wait…' : <>{registering ? 'Create account' : 'Sign in'}<ArrowRight size={18} aria-hidden="true"/></>}</Button>
          </form>
          <div className="auth-separator" aria-hidden="true"><span/><LockKeyhole size={13}/><span/></div>
          <p className="auth-mode-switch">{registering ? 'Already have an account? ' : 'New to DocuMind? '}<Link to={registering ? '/login' : '/register'} onClick={()=>{setError('');setPassword('');setShowPassword(false);}}>{registering ? 'Sign in' : 'Create an account'}<ArrowRight size={13} aria-hidden="true"/></Link></p>
          <div className="auth-privacy-note"><ShieldCheck size={16} aria-hidden="true"/><span>Your collections are visible only to you.</span></div>
        </div>
        <div className="auth-form-footer"><span className="auth-footer-dot"/>Private by design. Grounded by default.</div>
      </section>
    </div>
    <p className="auth-page-footnote"><BookOpen size={13} aria-hidden="true"/>Search less. Understand more.<span>DocuMind AI</span></p>
  </main>;
}
