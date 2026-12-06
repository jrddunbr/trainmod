# Remote Web CTC access

The Web CTC panel grants the Admin dispatch role to everyone who reaches it. Run [Caddy](https://caddyserver.com/) and [OAuth2 Proxy](https://oauth2-proxy.github.io/oauth2-proxy/) on the Minecraft host. Caddy serves HTTPS with a Let's Encrypt certificate. OAuth2 Proxy uses [authentik](https://goauthentik.io/) as an OpenID Connect (OIDC) broker so friends can sign in with Discord. An authentik group is the allowlist for dispatch access.

## Host and DNS

- Create an AAAA record for `ctc.example.com` pointing to your server's public IPv6 address. Replace `ctc.example.com` throughout this example. The example assumes the authentik broker also has a reachable HTTPS hostname, shown as `auth.example.com`.
- Allow inbound TCP 80 and 443 to Caddy for automatic certificate issuance, HTTP redirects, and HTTPS. Friends need IPv6 connectivity to reach the AAAA-only CTC site. IPv4 is outside this example. It can use a separate public reverse proxy or router port mappings where the ISP and router permit inbound connections.
- Keep `ip = "localhost"` and `port = 9343` in `config/trainmod-ctc.toml` and restart Minecraft. Keep OAuth2 Proxy on `127.0.0.1:4180`. Leave both backend ports unpublished and check that their listeners are loopback-only. This example assumes the three services share the host network namespace.

## Discord sign-in and dispatcher allowlist

1. Configure a [Discord OAuth source in authentik](https://docs.goauthentik.io/users-sources/sources/social-logins/discord/). For a source slug of `discord`, register `https://auth.example.com/source/oauth/callback/discord/` in the Discord Developer Portal. Add Discord to the authentik login screen and use the source's Discord account identifier for matching. Avoid linking accounts by username or email.
2. Create an authentik group called `ctc-dispatchers`. Have friends sign in with Discord and manually add only their confirmed Discord-linked accounts to this group. Leave automatic group assignment off.
3. Create an [OAuth2/OIDC application and provider](https://docs.goauthentik.io/add-secure-apps/providers/oauth2/create-oauth2-provider/) with application slug `ctc` and a confidential client. Register `https://ctc.example.com/oauth2/callback` as its strict redirect URI. Bind the `ctc-dispatchers` group to the application as its access requirement. Enable the default `openid` and `profile` mappings so the token includes the `groups` claim, and use the application's issuer URL from OIDC discovery.

Configure OAuth2 Proxy with the authentik provider's client ID and secret in `OAUTH2_PROXY_CLIENT_ID` and `OAUTH2_PROXY_CLIENT_SECRET`. Set `OAUTH2_PROXY_COOKIE_SECRET` from 32 random bytes, for example with `openssl rand -base64 32 | tr '+/' '-_'`. Load these secrets through a service environment file readable only by the service account and administrators.

```toml
provider = "oidc"
oidc_issuer_url = "https://auth.example.com/application/o/ctc/"
scope = "openid profile"
oidc_email_claim = "sub"
email_domains = ["*"]
allowed_groups = ["ctc-dispatchers"]
insecure_oidc_skip_nonce = false
http_address = "127.0.0.1:4180"
reverse_proxy = true
redirect_url = "https://ctc.example.com/oauth2/callback"
code_challenge_method = "S256"
upstreams = ["static://404"]

cookie_name = "__Host-ctc_session"
cookie_path = "/"
cookie_secure = true
cookie_httponly = true
cookie_samesite = "lax"
cookie_expire = "8h"
```

OAuth2 Proxy uses the broker's OIDC subject as the user identifier and requires `ctc-dispatchers` membership. Keep the group restriction and leave authentication and trusted-IP bypasses disabled. To remove access, remove the account from the group. To revoke existing proxy sessions immediately, rotate the cookie secret and restart OAuth2 Proxy.

Google can also be configured as a source in the same broker. Add Google-linked accounts to the dispatcher group only after confirming who owns them.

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

## Static website login link

Paste this HTML into the server's static website and replace the CTC hostname. The link opens the OAuth flow in the browser and returns the user to the CTC panel after sign-in.

```html
<a href="https://ctc.example.com/oauth2/start?rd=%2F">CTC Login</a>
```

## Check access from outside the host

- Click **CTC Login** and choose Discord on the broker's login screen. Sign-in should return an allowlisted dispatcher to the panel. Check that it loads live state and can issue a command on a test tower.
- In a new private window, check that `/` and `/api/state` return HTTP 401. A POST to `/api/command` with the correct public Origin should also return 401. Try signing in with a Discord account outside the dispatcher group and confirm it cannot reach the panel.
- Check that a POST to `/api/command` with a missing or foreign Origin returns HTTP 403, including with a valid session. Confirm that neither backend port is reachable from another machine.
