interface ProviderAnswer { llmProvider?: string; llmModel?: string; reason?: string }
const providerNames: Record<string, string> = {
  gemini: 'Google Gemini',
  groq: 'Groq',
  openrouter: 'OpenRouter',
};
const modelNotCalled = new Set(['NO_INDEXED_EVIDENCE', 'INSUFFICIENT_EVIDENCE']);
/** Show which live provider and model handled the answer, including automatic fallbacks. */
export default function AnswerProviderNote({ answer }: { answer: ProviderAnswer }) {
  if (!answer.llmProvider || answer.llmProvider === 'mock' || modelNotCalled.has(answer.reason ?? '')) return null;
  const provider = providerNames[answer.llmProvider] ?? answer.llmProvider;
  return <p className="answer-provider">AI provider: <strong>{provider}</strong>{answer.llmModel ? ` · ${answer.llmModel}` : ''}</p>;
}
