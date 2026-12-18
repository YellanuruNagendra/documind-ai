/** Decorative, local vector artwork: no remote assets or executable document content. */
export default function AuthArtwork() {
  return <svg className="auth-vault-art" viewBox="0 0 640 580" fill="none" aria-hidden="true" focusable="false">
    <defs>
      <linearGradient id="auth-vault-left" x1="110" y1="260" x2="337" y2="534" gradientUnits="userSpaceOnUse"><stop stopColor="#29208a"/><stop offset=".58" stopColor="#3022a7"/><stop offset="1" stopColor="#5534d6"/></linearGradient>
      <linearGradient id="auth-vault-right" x1="532" y1="260" x2="321" y2="522" gradientUnits="userSpaceOnUse"><stop stopColor="#8c46f0"/><stop offset=".55" stopColor="#6839de"/><stop offset="1" stopColor="#4026aa"/></linearGradient>
      <linearGradient id="auth-vault-rim" x1="152" y1="203" x2="518" y2="288" gradientUnits="userSpaceOnUse"><stop stopColor="#9b72ff"/><stop offset=".48" stopColor="#b88bff"/><stop offset="1" stopColor="#7248e6"/></linearGradient>
      <linearGradient id="auth-vault-paper" x1="183" y1="58" x2="357" y2="277" gradientUnits="userSpaceOnUse"><stop stopColor="#cbb8ff"/><stop offset=".26" stopColor="#a56af1"/><stop offset=".7" stopColor="#de8cfc"/><stop offset="1" stopColor="#ffc6ed"/></linearGradient>
      <linearGradient id="auth-vault-edge" x1="170" y1="54" x2="337" y2="325" gradientUnits="userSpaceOnUse"><stop stopColor="#fff1ff"/><stop offset=".5" stopColor="#e6b4ff"/><stop offset="1" stopColor="#bda6ff"/></linearGradient>
      <linearGradient id="auth-vault-window" x1="152" y1="305" x2="279" y2="433" gradientUnits="userSpaceOnUse"><stop stopColor="#9782fc" stopOpacity=".75"/><stop offset="1" stopColor="#e4adff" stopOpacity=".15"/></linearGradient>
      <linearGradient id="auth-vault-chat" x1="420" y1="321" x2="538" y2="417" gradientUnits="userSpaceOnUse"><stop stopColor="#c083fc"/><stop offset="1" stopColor="#6240d1"/></linearGradient>
      <radialGradient id="auth-vault-halo"><stop stopColor="#cb79ff" stopOpacity=".52"/><stop offset="1" stopColor="#8a51ff" stopOpacity="0"/></radialGradient>
      <filter id="auth-vault-shadow" x="-60%" y="-60%" width="220%" height="220%"><feGaussianBlur stdDeviation="19"/></filter>
      <filter id="auth-vault-glow" x="-60%" y="-40%" width="220%" height="180%"><feGaussianBlur stdDeviation="4"/></filter>
    </defs>
    <ellipse cx="326" cy="319" rx="276" ry="245" fill="url(#auth-vault-halo)"/>
    <g className="auth-art-circuits" stroke="#c6a6ff" strokeWidth="1.5" opacity=".32">
      <path d="M0 384l84-48q12-7 24 0l44 26m377-132 69-40q14-8 14-22v-10M36 558l121-70q10-6 20 0l54 31m167-22 77 45q10 6 20 0l124-71M7 199l47 27q12 7 24 0l45-26m329-116 57-33q10-6 20 0l40 23"/>
      <path d="m11 470 51-30q10-6 10-18v-37m475 60 57 33q13 7 26 0"/>
      <circle cx="36" cy="558" r="4" fill="#b9a5ff"/><circle cx="569" cy="74" r="4" fill="#d3b0ff"/><circle cx="612" cy="158" r="4" fill="#b1caff"/>
    </g>
    <ellipse cx="337" cy="500" rx="171" ry="37" fill="#080e39" opacity=".62" filter="url(#auth-vault-shadow)"/>
    <g className="auth-vault-float">
      <path d="m124 228 188-108q13-7 26 0l184 106q20 12 0 24L338 356q-13 8-27 0L124 249q-18-11 0-21Z" fill="url(#auth-vault-rim)" stroke="#b493ff" strokeWidth="1.5"/>
      <path d="m146 230 171-98q8-4 16 0l166 96q10 6 0 12l-166 96q-8 4-16 0l-171-98q-8-4 0-8Z" fill="#30206f"/>
      {[0, 1, 2, 3, 4].map(index => <g key={index} transform={`translate(${index * 29} ${index * 17})`}>
        <path d="m179 107 160-92q13-8 13 8v218L179 342q-13 8-13-8V129q0-14 13-22Z" fill="url(#auth-vault-paper)"/>
        <path d="m179 107 160-92q13-8 13 8v218L179 342q-13 8-13-8V129q0-14 13-22Z" stroke="#f8cfff" strokeWidth="5" opacity=".55" filter="url(#auth-vault-glow)"/>
        <path d="m179 107 160-92q13-8 13 8" stroke="url(#auth-vault-edge)" strokeWidth="4"/>
        <path d="M166 311V129q0-14 13-22" stroke="#ffd7fa" strokeWidth="4"/>
        <path d="m207 239 22-13v-26l38-22v-27l27-16" stroke="#ffe3fc" strokeWidth="1.3" opacity=".42"/>
      </g>)}
      <path d="m112 241 205 118q9 5 17 0l196-113v169q0 14-12 21L337 541q-12 7-25 0L124 433q-12-7-12-21V241Z" fill="url(#auth-vault-left)"/>
      <path d="m326 363 204-117v169q0 14-12 21L337 541q-5 3-11 3V363Z" fill="url(#auth-vault-right)"/>
      <path d="m112 241 205 118q9 5 17 0l196-113" stroke="#d3a6ff" strokeWidth="2"/>
      <path d="m146 295 133 77v101l-120-69q-13-7-13-22V295Z" fill="url(#auth-vault-window)" stroke="#bdb3ff" strokeWidth="3"/>
      <path d="m160 313 17 10v73l-17-10v-73Zm29 17 17 10v73l-17-10v-73Zm29 17 17 10v73l-17-10v-73Zm29 17 17 10v73l-17-10v-73Z" fill="#e5b7ff" opacity=".52"/>
      <path d="M327 382v136" stroke="#bfa0ff" strokeOpacity=".3"/>
      <g className="auth-vault-message">
        <path d="m408 344 115-66q9-5 15 3l10 14-122 91-18-42Z" fill="#dbc2ff"/>
        <path d="m421 354 113-65q14-8 14 7v72q0 12-11 18l-78 45-26 33v-18l-12 7q-12 7-12-8v-69q0-15 12-22Z" fill="url(#auth-vault-chat)" stroke="#b990ff"/>
        <path d="m429 369 94-54m-94 76 94-54m-94 76 62-36" stroke="#ffe8ff" strokeWidth="8" strokeLinecap="round"/>
      </g>
    </g>
    <g className="auth-art-star" fill="#d3dcff"><path d="m532 124 3 10 10 3-10 3-3 10-3-10-10-3 10-3 3-10Z"/><path d="m105 278 2 7 7 2-7 2-2 7-2-7-7-2 7-2 2-7Z"/></g>
  </svg>;
}
