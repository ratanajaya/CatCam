# M3 local deployment preparation

Verified on 21 December 2026 against the existing uncommitted M3 work based on `250fa94`. Scope approved by the owner: keep work local; prepare and verify deployment tooling only. No cloud resources, IAM, billing, devices or desktop input were changed.

## Delivered

- **M3.P1:** A shared production configuration validator runs before Firebase initialization or listener creation. The offline `npm run check:config` command checks the same inputs without printing credentials. Database origins, project IDs, ports, emulator isolation, relay policy and the VM's 64-character lowercase hex secret format are covered. Invalid relay ports and partial configurations fail closed.
- **M3.P2:** Nine mocked Terraform plan tests cover deployment limits, firewall ports, scoped secret grants, pinned secret versions on both consumers, direct/relay policy, rotation, subnet override and rejected inputs. Image inputs now require an immutable Artifact Registry digest in the selected project and region. `subnet_cidr` implements the documented override.
- **M3.P3:** `tools/check-deployment.ps1` runs Bash syntax checking, backend checks, optional Firebase emulator regression, Terraform initialization with a read-only lockfile, formatting, validation and mocked plans. It stops on failure. It never invokes a real cloud plan/apply or executes the VM bootstrap.

## Verification

From the repository root in a fresh PowerShell using the PC's default Java 26:

```powershell
./tools/check-deployment.ps1 -WithFirebase
```

Passed: Bash syntax, TypeScript type checking and build, **13 backend unit tests** (including the configuration CLI success/failure smoke test), **one Firebase integration test** covering scoped pairing/rules/commands, Terraform initialization, recursive formatting, validation and **nine mocked plan tests**. Tools: Node 24, Terraform 1.13.5 and locked Google provider 7.46.2. Firebase emitted an existing transitive `url.parse()` deprecation warning. The emulators shut down after the test.

The first Firebase attempt used JDK 21 and correctly failed the CLI's Java 25 minimum check. Repeating in a fresh shell with the installed default Java 26 passed. Keep the Android and Firebase Java environments separate.

From `android/`, with the JDK 21 and Android SDK environment described in [TESTING.md](../TESTING.md):

```powershell
./gradlew.bat :station:assembleDebug :controller:assembleDebug testDebugUnitTest lintDebug :station:assembleRelease :controller:assembleRelease
```

Passed: both debug APKs, both optimized release APKs, **24 Android unit tests**, and lint with **zero errors and five warnings**. Most Android tasks used existing up-to-date outputs; no Android sources changed in these preparation checkpoints. No phone tests were rerun. Git whitespace validation passed. Existing unrelated work remains uncommitted and preserved.

## Limits and next action

Mocked plans validate configuration behavior; they do not prove Google permissions, Firebase project ownership, image availability, actual cost, VM installation, TURN connectivity or hosted media. Bash syntax does not execute or validate the installed coturn service. The configuration checker validates format and isolation, not credentials or network access. Docker packaging was not exercised.

M3.5b and M3.6b remain unchecked. The next hosted step needs a selected project, region/zone, account and explicit billing authorization. Adapt the existing emulator-only PC peer to hosted authentication and normal pairing, then verify direct media before hosted relay. M4 remains gated on the M3 exit checks. Galaxy A26, physical QR scanning, two-phone behavior and the prior rear-switch timestamp warning remain unverified.
