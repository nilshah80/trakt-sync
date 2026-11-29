# Watch Sync development

Read `README.md`, `STATUS.md` and `docs/development.md` before changing the app.

- Follow KISS and YAGNI. Fix demonstrated failures directly; remove superseded code and unused tools. Keep a fallback only when its purpose, bounds and regression coverage are clear.
- Use standard branch prefixes such as `feature/`, `bugfix/`, `docs/` and `chore/`. Never include AI tool names in branch names.
- Keep deployment **debuggable** and the visible version within **0.5.x**. **Ask the owner before any minor-version change**, including 0.6 or 1.0. Keep Android's internal versionCode increasing. The manifest is the version source.
- Shield owns playback tracking, OAuth refresh and all Trakt writes. Mac tooling is read-only after initial setup. Preserve package/component identities, account storage paths, signing key and Keystore aliases during updates.
- Preserve the user's current playback. Do not send player controls, open controls, reboot or reset app data unless the current task authorizes that action.
- Never embed personal device/server addresses, account names or title mappings in runtime/setup defaults. Select ADB/Cast targets explicitly; keep receiver trust and accounts per installation. Protocol constants and same-device loopback addresses are not personal configuration.
- Keep README focused on requirements, installation, setup and use. Put aggregate verification/task status in STATUS.md and test-maintenance details in docs/testing.md. Keep personal viewing logs and live account/history receipts in ignored captures, never public documentation. Group equivalent test inputs; raw case counts do not establish readiness.
- Never commit credentials, real account payloads, signing keys, signed playback URLs, generated APK/DEX/class files, runtime state or temporary evidence. Keep generated output in ignored build/capture folders.
- Use the isolated test packages; never instrument the live app UID. Run checks appropriate to the change and keep implemented, automated-tested and live-verified statuses distinct. Do not label the app stable while relevant verification remains open.
