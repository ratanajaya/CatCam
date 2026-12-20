# Cat Cam

Monitor the cats privately from a Samsung Galaxy A26 running Android 16. A plugged-in, wall-mounted Realme C53 running Android 15 should operate unattended on home Wi-Fi with minimal heat and reliable, high-quality video.

**Start a development session** by reading [the handoff](HANDOFF.md) and the next unchecked checkpoint in [development milestones](MILESTONES.md). Work on one checkpoint at a time. Each must leave a usable, verified baseline. The planning documents can be read without the original chat.

**Only the Realme C53 is required for development.** Build both APKs on the Windows PC. Test each app separately on the Realme before kiosk enrollment, and use the PC as a WebRTC test peer for calls. The Galaxy A26 remains the intended Controller. Its availability never blocks a checkpoint.

| Document | When to read it |
| --- | --- |
| [Product requirements](REQUIREMENTS.md) | Check agreed behavior, terminology, privacy and failure cases. |
| [Architecture](ARCHITECTURE.md) | Understand module boundaries, pairing, capture and the session lifecycle. |
| [Streaming and costs](STREAMING.md) | Choose a relay configuration and estimate Google Cloud traffic. |
| [Setup and testing](TESTING.md) | Prepare the Windows ARM64 toolchain, Realme C53 and acceptance tests. |
| [Development milestones](MILESTONES.md) | Find the next deliverable, checks and rules for stopping cleanly. |
| [Session handoff](HANDOFF.md) | Resume from verified evidence and update the next action. |

## How to interpret the plan

The product requirements reflect the owner's decisions. The implementation choices are proposals. Actual phone measurements decide which media configuration ships. Keep observed results separate from targets.

Use the [planning brief](https://chatgpt.com/space/page_70bfb9d4714c81918efc65c1e7576b6a) for the original discussion. Keep the local documents current as implementation proceeds. Record changed technical decisions and their evidence in the affected document.
