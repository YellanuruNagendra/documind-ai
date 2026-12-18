import { useId } from 'react';
import { Search } from './icons';

/** Searches only the currently loaded page; never implies a global document index. */
export default function PageSearch({ value, onChange, label }: { value: string; onChange: (value: string) => void; label: string }) {
  const id = useId();
  return <div className="page-search"><label htmlFor={id}><Search size={18}/><span>{label}</span></label><input id={id} type="search" value={value} onChange={event => onChange(event.target.value)} placeholder="Search this page…"/><small>Current page only</small></div>;
}
