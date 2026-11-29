# Security

## Supported scope

Security fixes target the current 0.5.x development line. Older experimental
versions are not separately maintained. This beta remains debuggable and needs
ADB and sensitive Android permissions during setup; use it only on devices and
accounts you control. Broader hardening is tracked in [STATUS.md](STATUS.md).

## Report privately

Use [GitHub's private vulnerability report form](https://github.com/nilshah80/trakt-sync/security/advisories/new).
If GitHub does not offer private reporting for this repository, open a contact-only
issue asking the maintainer to enable a private channel. Include no vulnerability,
exploit or sensitive details in that issue. Private vulnerability reporting must
be checked when the repository is made public.

Include the affected version, component, impact and minimal reproduction using
synthetic data. Never send passwords, OAuth tokens, session cookies, private keys,
raw account responses, signed media URLs or another person's viewing history.
Coordinate disclosure after the maintainer has had a chance to assess the report.
No response-time guarantee or bug bounty is offered.

## Safe handling

- Keep ADB restricted to a trusted network and authorized computers.
- Keep `.env`, `.state/`, `captures/` and `android/private/` private. Ignoring a file
  does not remove an already committed copy from Git history.
- Treat diagnostic files as personal data, even when credential fields are removed.
- Build and test in isolation. CI must not use production accounts, the live TV
  UID, maintainer signing keys or real Trakt writes.
- If a credential is exposed, revoke or rotate it before arranging cleanup.

See [privacy and data handling](docs/privacy.md) for storage, network access,
permissions and removal options.
