"""Seed the read-only demo workspace through the public API.

Creates (or reuses) the demo account configured by DOCUMIND_DEMO_EMAIL on the
backend, a "Demo Workspace" collection containing one sample document, and a
saved conversation with two grounded exchanges. Idempotent: re-running reuses
the existing account, collection, document and conversation.

Usage (from the repository root):
    DEMO_PASSWORD='a-strong-seed-password' python3 infra/seed_demo.py --base-url https://<your-vercel-url>

The demo password is only used to register/login during seeding. Visitors use
the passwordless "Explore demo" sign-in (POST /api/auth/demo-login); the
backend enforces read-only access for the demo identity server-side.
"""
import argparse
import http.cookiejar
import json
import os
import secrets
import sys
import time
import urllib.error
import urllib.request
import uuid

DEMO_COLLECTION_NAME = "Demo Workspace"
SAMPLE_FILENAME = "Getting Started with DocuMind.txt"
SAMPLE_TEXT = """Getting Started with DocuMind AI

This collection is a read-only demo. Its documents, answers and conversation
were seeded so visitors can explore the workspace without creating an account.

The violet kangaroo mascot of DocuMind QA drinks exactly forty-two cups of tea
every morning before testing software.

The mascot's name is Zorp the QA Kangaroo. Zorp works in Bengaluru and always
writes test cases on blue sticky notes.

On Fridays, Zorp reviews accessibility with a large magnifying glass and hunts
for slow-loading pages.

How DocuMind answers questions:
1. Upload a private PDF, DOCX or TXT file to a collection.
2. Ask a question. Retrieval searches only that collection.
3. The answer must quote exact source passages. If evidence is insufficient,
   DocuMind abstains instead of guessing.
"""
QUESTIONS = [
    "How many cups of tea does Zorp drink every morning?",
    "Where does Zorp work?",
]


class SeedError(RuntimeError):
    pass


def build_multipart(filename, content, boundary=None):
    boundary = boundary or ("----DocuMindSeed" + uuid.uuid4().hex)
    head = (
        f"--{boundary}\r\n"
        f'Content-Disposition: form-data; name="file"; filename="{filename}"\r\n'
        "Content-Type: text/plain; charset=utf-8\r\n\r\n"
    ).encode("utf-8")
    tail = f"\r\n--{boundary}--\r\n".encode("utf-8")
    return head + content + tail, f"multipart/form-data; boundary={boundary}"


class DemoClient:
    def __init__(self, base_url):
        self.base_url = base_url.rstrip("/")
        self.cookies = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.cookies))
        self.token = None

    def request(self, method, path, body=None, content_type="application/json", raw=None, timeout=180):
        headers = {}
        if self.token:
            headers["Authorization"] = f"Bearer {self.token}"
        if method not in ("GET", "HEAD"):
            csrf_status, csrf = self._raw("GET", "/api/auth/csrf", timeout=timeout)
            if csrf_status != 200 or not isinstance(csrf, dict) or "token" not in csrf:
                raise SeedError(f"CSRF bootstrap failed ({csrf_status})")
            headers[csrf.get("headerName", "X-XSRF-TOKEN")] = csrf["token"]
        data = raw
        if data is None and body is not None:
            data = json.dumps(body).encode("utf-8")
        if data is not None:
            headers["Content-Type"] = content_type
        status, payload = self._raw(method, path, data=data, headers=headers, timeout=timeout)
        if status >= 400:
            message = payload.get("message", "") if isinstance(payload, dict) else ""
            raise SeedError(f"{method} {path} -> {status} {message}".strip())
        return payload

    def _raw(self, method, path, data=None, headers=None, timeout=180):
        request = urllib.request.Request(self.base_url + path, data=data, method=method, headers=headers or {})
        try:
            with self.opener.open(request, timeout=timeout) as response:
                return response.status, self._decode(response.read())
        except urllib.error.HTTPError as error:
            return error.code, self._decode(error.read())

    @staticmethod
    def _decode(raw):
        if not raw:
            return {}
        try:
            return json.loads(raw)
        except (ValueError, UnicodeDecodeError):
            return {}

    def authenticate(self, email, password, display_name):
        try:
            payload = self.request("POST", "/api/auth/register", {"email": email, "password": password, "displayName": display_name})
        except SeedError as error:
            if " 409" not in str(error):
                raise
            payload = self.request("POST", "/api/auth/login", {"email": email, "password": password})
        self.token = payload.get("accessToken")
        if not self.token:
            raise SeedError("Authentication response did not include an access token")

    def ensure_collection(self):
        page = self.request("GET", "/api/collections?page=0&size=20")
        for item in page.get("items", []):
            if item.get("name") == DEMO_COLLECTION_NAME:
                return item["id"]
        created = self.request("POST", "/api/collections", {
            "name": DEMO_COLLECTION_NAME,
            "description": "Read-only sample workspace seeded for visitors. Uploads and changes are disabled for the demo account.",
        })
        return created["id"]

    def ensure_document_ready(self, collection_id, timeout_seconds=600):
        page = self.request("GET", f"/api/collections/{collection_id}/documents?page=0&size=20")
        for item in page.get("items", []):
            if item.get("name") == SAMPLE_FILENAME and item.get("status") == "READY":
                return
        body, content_type = build_multipart(SAMPLE_FILENAME, SAMPLE_TEXT.encode("utf-8"))
        self.request("POST", f"/api/collections/{collection_id}/documents", raw=body, content_type=content_type, timeout=300)
        deadline = time.time() + timeout_seconds
        while time.time() < deadline:
            page = self.request("GET", f"/api/collections/{collection_id}/documents?page=0&size=20")
            for item in page.get("items", []):
                if item.get("name") == SAMPLE_FILENAME:
                    if item.get("status") == "READY":
                        return
                    if item.get("status") == "FAILED":
                        raise SeedError("Sample document processing failed")
                    break
            time.sleep(3)
        raise SeedError("Timed out waiting for the sample document to become READY")

    def ensure_semantic_enabled(self, collection_id):
        try:
            status = self.request("GET", f"/api/collections/{collection_id}/search/status")
        except SeedError as error:
            print(f"Semantic status unavailable, skipping index build: {error}")
            return
        if not status.get("configured"):
            print("Semantic search not configured on this deployment; skipping index build.")
            return
        if status.get("enabled") and status.get("state") not in ("QUEUED", "PROCESSING"):
            print("Semantic index already enabled.")
            return
        print("Building semantic index (first run may take a few minutes)...")
        try:
            self.request("POST", f"/api/collections/{collection_id}/search/reindex", timeout=300)
        except SeedError as error:
            print(f"Semantic reindex could not start ({error}); continuing without it.")
            return
        deadline = time.time() + 600
        while time.time() < deadline:
            status = self.request("GET", f"/api/collections/{collection_id}/search/status")
            if status.get("enabled") and status.get("state") not in ("QUEUED", "PROCESSING"):
                print("Semantic index enabled.")
                return
            if status.get("error"):
                print(f"Semantic index issue: {status['error']}")
                return
            time.sleep(5)
        print("Semantic index still building; it finishes in the background.")

    def ensure_conversation(self, collection_id):
        page = self.request("GET", f"/api/chats?collectionId={collection_id}&page=0&size=1")
        items = page.get("items", [])
        if items:
            chat_id = items[0]["id"]
            messages = self.request("GET", f"/api/chats/{chat_id}/messages")
            if messages.get("items"):
                return chat_id
        else:
            chat_id = self.request("POST", f"/api/collections/{collection_id}/chats", {})["id"]
        for question in QUESTIONS:
            turn = self.request("POST", f"/api/chats/{chat_id}/messages",
                                 {"clientRequestId": str(uuid.uuid4()), "content": question}, timeout=300)
            assistant = (turn.get("assistant") or {}).get("content", "")
            print(f"  Q: {question}\n  A: {assistant[:160]}")
        return chat_id


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default=os.environ.get("DEMO_BASE_URL", "https://documind-ai-topaz-three.vercel.app"))
    parser.add_argument("--email", default=os.environ.get("DEMO_EMAIL", "demo@documind.demo"))
    parser.add_argument("--password", default=os.environ.get("DEMO_PASSWORD", ""))
    parser.add_argument("--display-name", default="DocuMind Demo")
    args = parser.parse_args()
    password = args.password
    if not password:
        password = secrets.token_urlsafe(24)
        print(f"No password supplied; generated seed password (save it for re-runs): {password}")
    print(f"Seeding demo workspace at {args.base_url} as {args.email} ...")
    client = DemoClient(args.base_url)
    client.authenticate(args.email, password, args.display_name)
    print("Authenticated.")
    collection_id = client.ensure_collection()
    print(f"Collection ready: {collection_id}")
    client.ensure_document_ready(collection_id)
    print("Sample document indexed (READY).")
    client.ensure_semantic_enabled(collection_id)
    chat_id = client.ensure_conversation(collection_id)
    print(f"Conversation seeded: {chat_id}")
    print("Demo seeding complete. Visitors can use 'Explore read-only demo' on the home page.")


if __name__ == "__main__":
    try:
        main()
    except SeedError as error:
        print(f"Seed failed: {error}", file=sys.stderr)
        sys.exit(1)
