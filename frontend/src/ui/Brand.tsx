import { useId } from 'react';
import { Link } from 'react-router-dom';
import { Brain } from './icons';

/** The same vector wordmark is used on workspace, authentication and system screens. */
export default function Brand({ className = '' }: { className?: string }) {
  const gradient = useId();
  return <Link to="/" className={'brand brand-brain ' + className}>
    <span className="brain-mark"><Brain size={32} color={`url(#${gradient})`}>
      <defs><linearGradient id={gradient} x1="0" y1="0" x2="1" y2="1"><stop stopColor="#a032ff"/><stop offset=".6" stopColor="#6523ed"/><stop offset="1" stopColor="#00ccff"/></linearGradient></defs>
    </Brain></span>
    <span className="brain-wordmark">DocuMind <span>AI</span><small>Private document intelligence</small></span>
    <span className="sr-only"> home</span>
  </Link>;
}
