interface Mode { developmentMode: boolean; llmProvider?: string; embeddingProvider?: string }
/** Separate search readiness from answer-provider readiness without claiming mock answers are real AI. */
export default function DevelopmentNote({ mode }: { mode: Mode }) {
  if (!mode.developmentMode) return null;
  const semantic=mode.embeddingProvider?.startsWith('local-semantic@') || mode.embeddingProvider?.startsWith('openai-compatible@');
  const message=mode.llmProvider==='mock' && semantic
    ? 'Semantic search is active. Answer generation is still in development mode.'
    : mode.llmProvider && mode.llmProvider!=='mock' && mode.embeddingProvider==='mock'
      ? 'Answer generation uses a real provider. Document search still uses the development index.'
      : 'Development mode: local test AI adapters are active.';
  return <p className="development-note">{message}</p>;
}
