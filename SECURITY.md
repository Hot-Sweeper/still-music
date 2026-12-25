# Security

Please do not open a public issue for a security problem. Use [private vulnerability reporting](https://github.com/Hot-Sweeper/still-music/security/advisories/new) instead, with the version, your system and the steps. You get an answer within seven days.

Fixes go into the newest release only.

## What to expect

- A home listens on its own machine only and lets in one Tailscale login. It is not made for the open internet.
- Desktop downloads are not code signed. Updates are checked against the sha512 in the release, Android updates also against the signing key.
- Plugins are programs by other people. The app shows what a plugin asks for and checks that its files stay the same, but it cannot make a bad plugin good. Add only those you trust.
