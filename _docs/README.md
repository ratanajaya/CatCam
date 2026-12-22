# Cat Cam

Monitor the cats privately from a Samsung Galaxy A26 running Android 16. A plugged-in, wall-mounted Realme C53 running Android 15 should operate unattended on home Wi-Fi with minimal heat and reliable, high-quality video.

**Start a development session** by reading [the handoff](HANDOFF.md) and the current [milestone](MILESTONES.md). Finish the remaining implementation and test fixtures for the whole milestone before running its integrated verification pass. If work spans sessions, resume where the handoff leaves off.

**Only the Realme C53 is required for development.** Build both APKs on the Windows PC. Test each app separately on the Realme before kiosk enrollment, and use the PC as a WebRTC test peer for calls. Reserve the Galaxy A26 for final validation after all Realme and PC work.

| Document | When to read it |
| --- | --- |
| [Product requirements](REQUIREMENTS.md) | Check agreed behavior, terminology, privacy and failure cases. |
| [Architecture](ARCHITECTURE.md) | Understand module boundaries, pairing, capture and the session lifecycle. |
| [Streaming and costs](STREAMING.md) | Choose a relay configuration and estimate Google Cloud traffic. |
| [Setup and testing](TESTING.md) | Prepare the Windows ARM64 toolchain, Realme C53 and acceptance tests. |
| [Development milestones](MILESTONES.md) | Find the next deliverable, checks and rules for stopping cleanly. |
| [Station operating guide](OPERATIONS.md) | Pair once using the Station code, recover the kiosk, protect the keys and install signed updates. |
| [Session handoff](HANDOFF.md) | Resume from verified evidence and update the next action. |

## How to interpret the plan

The product requirements reflect the owner's decisions. Architecture includes implemented behavior and future plans; consult the linked results for verified measurements and limits.

Use the [planning brief](https://chatgpt.com/space/page_70bfb9d4714c81918efc65c1e7576b6a) for the original discussion. Keep the local documents current as implementation proceeds. Record changed technical decisions and their evidence in the affected document.
