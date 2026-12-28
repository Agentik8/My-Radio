# Security Policy

## Supported versions

Security fixes are developed against the latest version on the default branch. Older releases may not receive fixes.

## Reporting a vulnerability

Please use GitHub's private vulnerability reporting feature for this repository (Security → Advisories → Report a vulnerability) when available. Do not publish credentials, private stream URLs, or other sensitive information in a public issue.

## Security design notes

- User-configurable HTTP streams are intentionally supported for compatibility. HTTPS should be preferred; the app asks for confirmation before saving an HTTP station.
- The app does not perform remote URL lookups while a user types. This avoids background requests to arbitrary hosts and redirect-based probing.
- Station and artwork URLs are validated as HTTP(S) and length-limited.
- Station data is stored locally with Android backup disabled.
- Diagnostic logs are bounded and do not include stream URLs.
- Public release builds must be signed with a persistent keystore stored in GitHub Actions secrets, never committed to the repository.
