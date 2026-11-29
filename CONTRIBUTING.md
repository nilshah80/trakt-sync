# Contributing

Watch Sync is a technical beta. Start with the [README](README.md),
[current status](STATUS.md), [architecture](docs/development.md) and
[test guide](docs/testing.md). Small, focused fixes are welcome.

## Report a problem

Use the bug-report template. Include the app version, TV model/Android version,
region, provider and media type, expected behavior, and what actually happened.
Explain any pause, seek, app switch or standby near the failure. A title is
optional; never include personal viewing receipts or raw account responses.

Review diagnostic output before sharing it. Remove account/profile names,
network addresses, device identifiers, tokens, cookies, webhook URLs, signed
playback URLs and viewing-history IDs. Security issues belong in the
[private reporting channel](SECURITY.md), not a public issue.

## Make a change

1. Open an issue for a substantial feature or architecture change.
2. Create a focused branch and follow KISS and YAGNI. Fix a demonstrated failure;
   avoid new modes, dependencies or fallbacks without evidence and clear bounds.
3. Keep provider evidence in its adapter and common completion/delivery in the
   shared engine and writer. Preserve package identities and account storage.
4. Add a meaningful regression for behavior changes, using minimized synthetic
   fixtures. Run the relevant [checks](docs/testing.md).
5. Update user-facing documentation or status when behavior or verified scope
   changes. Distinguish implemented, automated-tested and live-verified results.
6. Submit a pull request describing the problem, resulting behavior, validation
   and remaining limitations.

Never test against another person's TV or account. Use isolated test packages;
do not instrument the live app UID or operate playback without authorization.
Keep deployment debuggable and within 0.5.x. The manifest is the version source;
minor-version changes require maintainer approval.

Do not commit signing keys, credentials, account payloads, runtime databases,
viewing logs, APK/DEX/class files or other generated output. CI builds use
disposable keys and synthetic data. Real provider testing is separate from hosted validation. The hosted workflow is
manual-only; contributors should run the relevant local checks and maintainers can
request the isolated emulator run before a deployment.

## Community and licensing

Be respectful, specific and constructive. Review the code rather than attacking
the contributor. Maintainers may remove abusive or privacy-invasive content.
There is no guaranteed response time or support SLA.

By submitting a contribution, you agree that your original contribution is
provided under this project's [MIT license](LICENSE). Identify reused material
and preserve its required notices; see [third-party notices](THIRD_PARTY_NOTICES.md).
