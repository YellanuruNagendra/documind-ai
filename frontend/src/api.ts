export interface Profile { id: string; email: string; displayName: string }
interface Session { accessToken: string; expiresAt: string; user: Profile }
let session: Session | null = null;
let pendingRefresh: Promise<Session | null> | null = null;
let bootstrap: Promise<Session | null> | null = null;
export class ApiError extends Error {
  constructor(public status: number, message: string) { super(message); }
}
export interface UploadProgress { loaded: number; total: number | null }
export interface ApiOptions extends RequestInit { onUploadProgress?: (progress: UploadProgress) => void }

/** Upload-only transport. Authentication, CSRF and 401 refresh remain in the shared request pipeline. */
function transfer(path: string, options: ApiOptions, headers: Headers): Promise<Response> {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    const signal = options.signal;
    const abort = () => xhr.abort();
    const cleanup = () => signal?.removeEventListener('abort', abort);
    if (signal?.aborted) { reject(new DOMException('Request aborted.', 'AbortError')); return; }
    xhr.open(options.method || 'POST', path);
    xhr.withCredentials = true;
    headers.forEach((value, key) => xhr.setRequestHeader(key, value));
    xhr.upload.addEventListener('progress', event => options.onUploadProgress?.({ loaded: event.loaded, total: event.lengthComputable ? event.total : null }));
    xhr.onload = () => {
      cleanup();
      if (xhr.status < 200 || xhr.status > 599) { reject(new ApiError(0, 'The upload response was interrupted. Check your documents before retrying.')); return; }
      const responseHeaders = new Headers();
      for (const line of xhr.getAllResponseHeaders().trim().split(/[\r\n]+/)) {
        const colon = line.indexOf(':');
        if (colon > 0) responseHeaders.append(line.slice(0, colon).trim(), line.slice(colon + 1).trim());
      }
      resolve(new Response(xhr.status === 204 ? null : xhr.responseText, { status: xhr.status, headers: responseHeaders }));
    };
    xhr.onerror = () => { cleanup(); reject(new ApiError(0, 'The upload connection was interrupted. Check your documents before retrying.')); };
    xhr.ontimeout = () => { cleanup(); reject(new ApiError(0, 'The upload timed out. Check your documents before retrying.')); };
    xhr.onabort = () => { cleanup(); reject(new DOMException('Request aborted.', 'AbortError')); };
    signal?.addEventListener('abort', abort, { once: true });
    try { xhr.send(options.body as FormData); } catch (error) { cleanup(); reject(error); }
  });
}
export const currentUser = () => session?.user ?? null;
function setSession(value: Session | null) {
  session = value;
  window.dispatchEvent(new Event('sessionchange'));
}
/** Turn browser network rejections into actionable messages while preserving aborts. */
async function reachableFetch(input: RequestInfo | URL, init: RequestInit | undefined, message: string): Promise<Response> {
  try { return await fetch(input, init); }
  catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') throw error;
    throw new ApiError(0, message);
  }
}
async function request<T>(path: string, options: ApiOptions = {}, authenticated = false, responseType: 'json' | 'blob' = 'json'): Promise<T> {
  const headers = new Headers(options.headers);
  if (options.body && !(options.body instanceof FormData)) headers.set('Content-Type', 'application/json');
  if (authenticated && session) headers.set('Authorization', `Bearer ${session.accessToken}`);
  if (options.method && !['GET', 'HEAD'].includes(options.method)) {
    const response = await reachableFetch('/api/auth/csrf', { credentials: 'same-origin', cache: 'no-store' }, 'Unable to start a secure request. Check your connection and try again.');
    if (!response.ok) throw new ApiError(response.status, 'Unable to initialize a secure request.');
    const csrf = await response.json();
    headers.set(csrf.headerName, csrf.token);
  }
  const { onUploadProgress, ...fetchOptions } = options;
  const response = onUploadProgress && options.body instanceof FormData
    ? await transfer(path, options, headers)
    : await reachableFetch(path, { ...fetchOptions, headers, credentials: 'same-origin', cache: 'no-store' }, 'Unable to reach DocuMind. Check your connection and try again.');
  if (!response.ok) {
    const error = await response.json().catch(() => ({}));
    throw new ApiError(response.status, error.message || 'The request failed. Please try again.');
  }
  return response.status === 204 ? undefined as T : responseType === 'blob' ? response.blob() as Promise<T> : response.json();
}
export function refreshSession(): Promise<Session | null> {
  if (!pendingRefresh) {
    const rotate = async () => {
      try { const value = await request<Session>('/api/auth/refresh', { method: 'POST' }); setSession(value); return value; }
      catch (error) { if (error instanceof ApiError && error.status === 401) { setSession(null); return null; } throw error; }
    };
    // Serialize rotations between tabs sharing the HttpOnly refresh cookie where supported.
    pendingRefresh = (navigator.locks ? navigator.locks.request('documind-refresh', async () => await rotate()).then(value => value) : rotate())
      .finally(() => { pendingRefresh = null; });
  }
  return pendingRefresh!;
}
export function initializeSession() { bootstrap ??= refreshSession(); return bootstrap; }
export async function authenticate(mode: 'login' | 'register', input: object) {
  const value = await request<Session>(`/api/auth/${mode}`, { method: 'POST', body: JSON.stringify(input) });
  setSession(value);
}
/** Sign in to the seeded read-only demo workspace (see docs/live-deployment.md). */
export async function demoAuthenticate() {
  const value = await request<Session>('/api/auth/demo-login', { method: 'POST' });
  setSession(value);
}
export async function logout() {
  await request<void>('/api/auth/logout', { method: 'POST' });
  setSession(null);
}
export async function api<T>(path: string, options: ApiOptions = {}, responseType: 'json' | 'blob' = 'json'): Promise<T> {
  try { return await request<T>(path, options, true, responseType); }
  catch (error) {
    if (!(error instanceof ApiError) || error.status !== 401) throw error;
    if (!(await refreshSession())) throw new ApiError(401, 'Your session expired. Please sign in again.');
    return request<T>(path, options, true, responseType);
  }
}
export function updateLocalProfile(user: Profile) { if (session) setSession({ ...session, user }); }
