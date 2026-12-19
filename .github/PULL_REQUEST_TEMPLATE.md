## Summary
<!-- Describe what changed in 2–4 concise bullets. Remember: PR title becomes the squash commit subject on main (`type(scope): short summary`). -->
-

## Why
<!-- Explain the problem, user need, or linked issue (e.g., Closes #123). -->

## How to Review & Test
<!-- Point reviewers to key files and exact steps to verify behavior. -->
1.

## Verification
<!-- Mark actual results honestly: PASS / FAIL / NOT RUN (with reason). -->
| Check | Status | Notes |
|---|---|---|
| `./gradlew testDebugUnitTest` | `NOT RUN` | |
| `./gradlew lintDebug` | `NOT RUN` | |
| `./gradlew assembleDebug` | `NOT RUN` | |
| Real Android device test | `NOT RUN` | Device model / Android version: |

## Screenshots (UI changes)
<!-- Attach before/after screenshots if UI changed. Ensure no API keys or private chats are visible. -->
N/A

## Safety, Privacy & Quality Checklist
- [ ] PR title follows Conventional Commits (`feat|fix|docs|refactor|test|chore|perf|ci|build|security`)
- [ ] No secrets, API keys, keystores, or personal data committed
- [ ] System bar / gesture navigation insets and Arabic RTL checked (if UI changed)
- [ ] Unit tests and documentation updated as needed
- [ ] Contribution is original work compatible with Apache License 2.0
