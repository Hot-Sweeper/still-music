# Contributing

Thanks for helping. Bug reports, translations, fixes and ideas are all welcome.

## Report a bug

Say what you did, what you expected and what happened, with your system and the version from Settings, Updates. Please leave out private things: home addresses, song files, listening data.

## Change something

1. For anything bigger than a small fix, open an issue first, so nobody works for nothing.
2. Set up the project: [docs/building.md](docs/building.md).
3. Keep the change small and about one thing. Add or change a test when behaviour changes.
4. Run `npm --prefix desktop run check`, and for Android `./gradlew :app:testDebugUnitTest`.
5. Open a pull request that says what a person using the app will notice. Add a screenshot for visible changes.

## House rules

- **Private.** No accounts, telemetry or cloud services. New network requests need a good reason and a line in [docs/architecture.md](docs/architecture.md).
- **No music sources in this repository,** and no code that takes songs from streaming services. Sources are [plugins](docs/plugins.md) that people add themselves.
- **Calm.** OLED black first, then dark and light; every change has to work in all three. No status dots. Use the kit's colours, icons and timings.
- **Both languages.** Every word goes into `strings/en.json` and `strings/de.json`.
- **Do not edit the kit copies** (`app/vendor/still/`, `android/still-kit/`, `scripts/still/`).

## How changes land

Development happens in a private repository that also holds one person's own setup, and this one gets its state with every release. An accepted pull request is merged here and carried over, with your name on it.

## License

Your contribution is licensed under the [Mozilla Public License 2.0](LICENSE), like the rest. By opening a pull request you also allow the maintainer to offer the project, your contribution included, under another open source license later. You keep your copyright.
