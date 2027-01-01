# PocketPCX v5.0 — Secure Production Release Signing Guide

Never commit, hardcode, paste into chat, or log production keystore files or passwords.

## 1. Generate a Production Keystore (One-Time, Offline)

Run this on a trusted workstation outside the Git repository:

```bash
mkdir -p ~/.pocketpcx-keys
chmod 700 ~/.pocketpcx-keys

keytool -genkeypair -v \
  -keystore ~/.pocketpcx-keys/pocketpcx-release.jks \
  -storetype PKCS12 \
  -alias pocketpcx \
  -keyalg RSA -keysize 4096 \
  -validity 10000
```

- `keytool` will prompt interactively for the keystore password — do **not** pass it on the command line.
- Back up `pocketpcx-release.jks` and the alias/password in an encrypted password manager. Losing the signing key prevents shipping in-place updates for `com.pocketpcx.desktop`.

## 2. Sign Using Environment Variables (No Password in Command History or `ps`)

`scripts/build_apk.sh` reads `env:POCKETPCX_KS_PASS` (and optional `env:POCKETPCX_KEY_PASS`) via `apksigner`, so passwords never appear in process arguments:

```bash
export POCKETPCX_KEYSTORE="$HOME/.pocketpcx-keys/pocketpcx-release.jks"
export POCKETPCX_KEY_ALIAS="pocketpcx"
read -rs POCKETPCX_KS_PASS && export POCKETPCX_KS_PASS

./scripts/build_apk.sh

# Clear secret from shell environment immediately
unset POCKETPCX_KS_PASS POCKETPCX_KEY_PASS
```

If `POCKETPCX_KEYSTORE` is set while `POCKETPCX_KS_PASS` is empty, `build_apk.sh` aborts instead of falling back to a default password.

## 3. Verify the Signed Release APK

```bash
apksigner verify --verbose --print-certs build-apk/PocketPCX-release-arm64.apk
sha256sum build-apk/PocketPCX-release-arm64.apk
```

Confirm:
- `Verifies`
- `Verified using v2 scheme (APK Signature Scheme v2): true`
- `Verified using v3 scheme (APK Signature Scheme v3): true`
- Signer DN matches your production certificate (NOT `CN=PocketPC X Debug`).

## 4. CI/CD (GitHub Actions / Automated Builds)

Store the following as encrypted repository secrets:
- `POCKETPCX_KEYSTORE_B64`: base64-encoded `.jks` file
- `POCKETPCX_KEY_ALIAS`: key alias
- `POCKETPCX_KS_PASS`: keystore password
- `POCKETPCX_KEY_PASS`: key password (if different from keystore password)

Decode into a temporary file with `chmod 600` in the runner, run `./scripts/build_apk.sh`, and delete the temporary keystore in an `always()` cleanup step.

## 5. Never Commit Keystores

Verify `.gitignore` excludes `*.jks`, `*.keystore`, `*.p12`, and `*.pk8`.
