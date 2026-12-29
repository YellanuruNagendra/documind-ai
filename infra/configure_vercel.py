"""Generate same-origin API routing after the HTTPS backend hostname is known."""
import argparse
import ipaddress
import json
from pathlib import Path
from urllib.parse import urlsplit


def configuration(origin):
    url = urlsplit(origin)
    if (url.scheme != "https" or not url.hostname or url.username or url.password
            or url.query or url.fragment or url.path not in ("", "/") or url.port not in (None, 443)):
        raise ValueError("Use only the public HTTPS backend origin, without credentials, a path, or query.")
    hostname = url.hostname.lower()
    if hostname == "localhost" or "." not in hostname:
        raise ValueError("The backend must have a public hostname.")
    try:
        ipaddress.ip_address(hostname)
    except ValueError:
        pass
    else:
        raise ValueError("Use the hosting provider's public HTTPS hostname.")
    return {
        "$schema": "https://openapi.vercel.sh/vercel.json",
        "framework": "vite",
        "buildCommand": "npm run build",
        "outputDirectory": "dist",
        "rewrites": [
            {"source": "/api/:path*", "destination": origin.rstrip("/") + "/api/:path*"},
            {"source": "/((?!api(?:/|$)).*)", "destination": "/index.html"},
        ],
        "headers": [
            {"source": "/(.*)", "headers": [
                {"key": "X-Content-Type-Options", "value": "nosniff"},
                {"key": "X-Frame-Options", "value": "DENY"},
                {"key": "Referrer-Policy", "value": "no-referrer"},
                {"key": "Permissions-Policy", "value": "camera=(), microphone=(), geolocation=()"},
            ]},
            {"source": "/api/:path*", "headers": [
                {"key": "Cache-Control", "value": "private, no-store"},
            ]},
            {"source": "/((?!api(?:/|$)).*)", "headers": [
                {"key": "Content-Security-Policy", "value": "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' blob: data:; font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'"},
            ]},
            {"source": "/assets/(.*)", "headers": [
                {"key": "Cache-Control", "value": "public, max-age=31536000, immutable"},
            ]},
            {"source": "/fonts/(.*)", "headers": [
                {"key": "Cache-Control", "value": "public, max-age=31536000, immutable"},
            ]},
            {"source": "/demo/(.*)", "headers": [
                {"key": "Cache-Control", "value": "public, max-age=86400"},
            ]},
            {"source": "/images/(.*)", "headers": [
                {"key": "Cache-Control", "value": "public, max-age=604800"},
            ]},
            {"source": "/favicon.ico", "headers": [
                {"key": "Cache-Control", "value": "public, max-age=604800"},
            ]},
            {"source": "/og-image.jpg", "headers": [
                {"key": "Cache-Control", "value": "public, max-age=604800"},
            ]},
        ],
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--backend-origin", required=True)
    args = parser.parse_args()
    try:
        config = configuration(args.backend_origin)
    except ValueError as error:
        parser.error(str(error))
    target = Path(__file__).resolve().parents[1] / "frontend" / "vercel.json"
    target.write_text(json.dumps(config, indent=2) + "\n")
    print("Configured frontend/vercel.json for the HTTPS backend.")
