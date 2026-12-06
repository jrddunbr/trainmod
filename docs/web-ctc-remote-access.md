# Remote Web CTC access

The Web CTC panel grants the Admin dispatch role to everyone who reaches it. For a small group of dispatchers, run [Caddy](https://caddyserver.com/) and [OAuth2 Proxy](https://oauth2-proxy.github.io/oauth2-proxy/) on the Minecraft host. Caddy serves HTTPS with a Let's Encrypt certificate. OAuth2 Proxy signs users in with Google and admits only the accounts in a local allowlist. The same design can use an OIDC broker that federates Discord or Google. For that setup, restrict the broker's CTC application to invited accounts using each provider's stable account ID, and configure OAuth2 Proxy to use the broker's OIDC issuer.

## Host and DNS

- Create an AAAA record for `ctc.example.com` pointing to your server's public IPv6 address. Replace `ctc.example.com` throughout this example. Publish an A record only if the same site is also reachable at that IPv4 address.
- Allow inbound TCP 80 and 443 to Caddy for automatic certificate issuance, HTTP redirects, and HTTPS. Friends need IPv6 connectivity when you publish only an AAAA record.
- Keep `ip = "localhost"` and `port = 9343` in `config/trainmod-ctc.toml` and restart Minecraft. Keep OAuth2 Proxy on `127.0.0.1:4180`. Leave both backend ports unpublished and check that their listeners are loopback-only. This example assumes the three services share the host network namespace.

## Google sign-in and account allowlist

Create a Google OAuth web application with `https://ctc.example.com/oauth2/callback` as an authorized redirect URI. If its consent screen is in testing mode, add your friends as Google test users as well. Put the exact Google account email addresses, one per line, in `/etc/oauth2-proxy/ctc-allowed-emails.txt`. Give the OAuth2 Proxy service read access to that file.

Use the following OAuth2 Proxy configuration. Supply `OAUTH2_PROXY_CLIENT_ID`, `OAUTH2_PROXY_CLIENT_SECRET`, and `OAUTH2_PROXY_COOKIE_SECRET` through the service's environment using a file readable only by the service account and administrators. Generate the cookie secret from 32 random bytes, for example with `openssl rand -base64 32 | tr '+/' '-_'`.

```toml
provider = "google"
http_address = "127.0.0.1:4180"
reverse_proxy = true
redirect_url = "https://ctc.example.com/oauth2/callback"
authenticated_emails_file = "/etc/oauth2-proxy/ctc-allowed-emails.txt"
code_challenge_method = "S256"
upstreams = ["static://404"]

cookie_name = "__Host-ctc_session"
cookie_path = "/"
cookie_secure = true
cookie_httponly = true
cookie_samesite = "lax"
cookie_expire = "8h"
```

Keep TLS and verified accounts required. Leave domain-wide admission, authentication bypass rules, and trusted-IP bypasses disabled. To remove access, update the allowlist and restart OAuth2 Proxy. To invalidate all existing sessions immediately, rotate the cookie secret and restart the service.

## Caddy

This Caddyfile reserves `/oauth2/` for the login flow and checks every other request, including API requests, with OAuth2 Proxy before forwarding it. CTC expects its local Host header and rejects forwarding headers. The proxy checks the public HTTPS Origin on POST requests before translating it to CTC's local HTTP origin.

```caddyfile
ctc.example.com {
	tls {
		issuer acme https://acme-v02.api.letsencrypt.org/directory
	}

	handle /oauth2/* {
		reverse_proxy 127.0.0.1:4180 {
			header_up -X-Forwarded-Uri
		}
	}

	handle {
		@invalidPost {
			method POST
			not header Origin https://ctc.example.com
		}

		route {
			respond @invalidPost 403

			forward_auth 127.0.0.1:4180 {
				uri /oauth2/auth
			}

			reverse_proxy 127.0.0.1:9343 {
				header_up Host {upstream_hostport}
				header_up -Forwarded
				header_up -X-Forwarded-For
				header_up -X-Forwarded-Host
				header_up -X-Forwarded-Proto
				header_up Origin "^https://ctc[.]example[.]com$" "http://127.0.0.1:9343"
				header_up -Cookie
				header_up -Authorization
			}
		}
	}
}
```

If you change the CTC port, update both the upstream address and the rewritten origin. Run `caddy validate --config /etc/caddy/Caddyfile` before reloading Caddy.

## Check access from outside the host

- Visit `https://ctc.example.com/oauth2/sign_in?rd=%2F` to sign in. Sign-in should return an allowlisted account to the panel. Check that it loads live state and can issue a command on a test tower.
- In a new private window, check that `/` and `/api/state` return HTTP 401. A POST to `/api/command` with the correct public Origin should also return 401. Try signing in with a Google account outside the allowlist and confirm it cannot reach the panel.
- Check that a POST to `/api/command` with a missing or foreign Origin returns HTTP 403, including with a valid session. Confirm that neither backend port is reachable from another machine.
