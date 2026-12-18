import { useId, type CSSProperties } from 'react';
import { ArrowUp, Check, RotateCcw } from '../ui/icons';

export type CloudState = 'idle' | 'sending' | 'processing' | 'success' | 'error';

/** Original decorative vector, with its fill driven by measured transfer progress. */
export default function UploadCloud({ state, progress }: { state: CloudState; progress: number | null }) {
  const id = useId();
  const silhouette = 'M70 168C43 168 25 149 25 126c0-22 16-40 38-43 5-29 28-49 57-49 28 0 51 18 57 44 5-2 11-3 17-3 28 0 50 22 50 50 0 24-19 43-44 43H70Z';
  const style = { '--transfer': progress ?? 0 } as CSSProperties;
  const Icon = state === 'success' ? Check : state === 'error' ? RotateCcw : ArrowUp;
  return <div className="upload-cloud" data-state={state} style={style} aria-hidden="true">
    <div className="cloud-orbit"/><div className="cloud-shadow"/>
    <svg className="ui-illustration cloud-shape" viewBox="0 0 280 210" focusable="false">
      <defs>
        <linearGradient id={`${id}-body`} x1="0" y1="0" x2=".7" y2="1"><stop stopColor="#f4faff"/><stop offset=".45" stopColor="#cfe3ff"/><stop offset="1" stopColor="#8fb8ee"/></linearGradient>
        <linearGradient id={`${id}-fill`} x1="0" y1="0" x2=".4" y2="1"><stop className="cloud-fill-top" stopColor="#86bcff"/><stop className="cloud-fill-bottom" offset="1" stopColor="#2a6fdf"/></linearGradient>
        <linearGradient id={`${id}-shine`} x1="0" y1="0" x2="0" y2="1"><stop stopColor="#fff" stopOpacity=".8"/><stop offset="1" stopColor="#fff" stopOpacity="0"/></linearGradient>
        <clipPath id={`${id}-clip`}><path d={silhouette}/></clipPath>
      </defs>
      <path d={silhouette} fill={`url(#${id}-body)`} stroke="#ffffffb3" strokeWidth="2"/>
      <g clipPath={`url(#${id}-clip)`}>
        <rect className="cloud-liquid" x="0" y="0" width="280" height="210" fill={`url(#${id}-fill)`}/>
        <ellipse cx="105" cy="57" rx="69" ry="34" fill={`url(#${id}-shine)`}/>
        <path d="M48 118c0-12 6-22 16-28M80 64c9-15 24-19 39-15" fill="none" stroke="#fff" strokeOpacity=".65" strokeWidth="4" strokeLinecap="round"/>
      </g>
    </svg>
    <span className="cloud-symbol"><Icon size={36}/></span>
    <span className="cloud-glint glint-one"/><span className="cloud-glint glint-two"/>
  </div>;
}
