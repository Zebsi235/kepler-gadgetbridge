# Personal Voice relay

This is a single-user interpreter on the phone owner's own Linux computer. It binds one private IPv4 address on TCP 8471. Keep the port off public networks and do not forward it. The paired phone can submit one short text and a subset of fixed actions. No audio, address book, history or phone commands cross the link. Names can still appear in unmatched text. Only the phone can act.

## Setup

Use an unprivileged user account, preferably dedicated to Voice. Install Python 3, python3-cryptography and the official CLI for each plan you intend to use. Check the provider's current terms and your plan before enabling a route. Sign in personally with the official CLI. Confirm plan authentication and disable extra usage or credit purchases in the provider account. A CLI login does not guarantee included usage. Never transfer login files, proxy another person's subscription or expose the service to other users.

* [Claude Code authentication and usage](https://code.claude.com/docs/en/legal-and-compliance). The unmodified CLI must be signed in by its own user. Keep this option off if the intended use is unclear.
* [Codex non-interactive mode](https://developers.openai.com/codex/noninteractive/). Use the official CLI signed in with ChatGPT. Check the installed version supports the flags in interpret.py.
* Explicit API routes use separate billing and the owner's private keys. Trial can consume quota and incur costs. There is no automatic switch between providers or billing methods.

From this directory, install the two Python files and service. The relay runs the CLI in an empty temporary directory with a small environment. The signed-in account remains a trust boundary. Run no unrelated plugins or tools under that account.

    install -d -m700 ~/.local/lib/kepler-voice ~/.local/state/kepler-voice ~/.config/kepler ~/.config/systemd/user
    install -m600 relay.py interpret.py ~/.local/lib/kepler-voice/
    install -m600 kepler-voice.service ~/.config/systemd/user/
    touch ~/.config/kepler/voice.env
    chmod 600 ~/.config/kepler/voice.env

Set VOICE_ADDRESS to this computer's private IPv4 address in voice.env. Enable only verified routes. All are off by default. VOICE_DAILY_LIMIT caps accepted requests over a rolling day across all routes, including failed attempts. It is a request limit, not a money limit. Set a separate budget with each paid provider before configuring VOICE_CLAUDE_KEY or VOICE_OPENAI_KEY. Do not put keys in the app, repository, pairing line or logs.

    VOICE_ADDRESS=192.168.1.21
    VOICE_DAILY_LIMIT=30
    VOICE_CODEX_PLAN=yes
    VOICE_CLAUDE_PLAN=yes

    systemctl --user daemon-reload
    systemctl --user enable --now kepler-voice.service
    systemctl --user is-active kepler-voice.service
    python3 ~/.local/lib/kepler-voice/relay.py pair --address 192.168.1.21

Use your own address in place of the example. Paste the private line in Voice Helper within five minutes. It contains the server certificate pin and a one-time random secret. The pinned TLS exchange provisions one client certificate in Android Keystore. Subsequent requests require mutual TLS. Turn on automatic time on both devices. A stale request or mismatched clock fails closed. The phone must have a private route to the computer. Choose one paired route in Voice settings. A local phrase never calls the helper.

## Revocation

Disconnect in the helper and revoke on the computer. For a lost phone, revoke on the computer immediately. Re-pair after changing enabled routes or when the 90-day phone certificate expires. The server certificate lasts one year. To rotate it, stop the service, revoke pairing, move server.pem and key.pem out of the state directory and restart. Generate a new pairing line.

    python3 ~/.local/lib/kepler-voice/relay.py revoke --address 192.168.1.21
    systemctl --user restart kepler-voice.service

Check with synthetic text only. A timeout, malformed proposal, disabled action or missing provider must never fall back to another service. The local quota database contains random request IDs and times. The interpreter keeps no conversation memory. Provider retention and any CLI diagnostics are subject to provider settings.
