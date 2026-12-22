# Cat Cam product requirements

Monitor the cats privately from a Samsung Galaxy A26 running Android 16. A plugged-in, wall-mounted Realme C53 running Android 15 should operate unattended on home Wi-Fi with minimal heat and reliable, high-quality video. Support one Station and one Controller first. Keep device identity separate from the user account so a future Controller can manage several Stations.

## Vocabulary

Use these names consistently in documentation, UI, architecture and source identifiers.

| Term | Meaning |
| --- | --- |
| Cat Cam Station | Android app installed on the camera phone. |
| Cat Cam Controller | Android app installed on the everyday phone. |
| Station | Physical Realme C53, Android 15, wall-mounted, continuously powered, home Wi-Fi. |
| Controller | Physical Samsung Galaxy A26, Android 16, used on Wi-Fi and mobile data. |
| Live View | Real-time monitoring with video and audio. |
| Local Recording | On-demand recording saved to the Station's internal storage. |
| Video Intercom | Two-way video and audio communication. |
| Remote Management | Remote configuration, health monitoring and operational control of the Station. |
| Station Pairing | Secure association of a Station with an authorized Controller. |

## Live View

- **Stream on demand.** Keep the Station connected around the clock. Leave the camera and microphone idle until Live View, Local Recording or Video Intercom needs them. This reduces heat and upload use between sessions.
- Provide low-latency Live View over Wi-Fi and mobile data with adjustable resolution, frame rate, bitrate and audio. Reconnect automatically after interruptions.
- **Allow continuous viewing on demand.** Support long Live View and Video Intercom sessions without a daily viewing limit. Stop idle transmission when the session ends.
- **Require internet access for session setup.** Both phones must reach Google Cloud to start or re-establish a session, even on the same Wi-Fi. There is no separate offline connection mode.
- Mount the Station with the screen facing the cats. Use the front camera by default and let the user switch between the Station’s front and rear cameras from Cat Cam Controller.

[Realme’s C53 specifications](https://www.realme.com/global/realme-c53/specs) list 720p at 30 fps for the front camera and 1080p at 30 fps for the rear. The mount puts the display and front camera toward the cats. The rear camera and flashlight face the wall. Confirm the actual framing before final installation.

## Local Recording

- Start and stop Local Recording remotely while Live View continues. Target 1080p where feasible and protect free space on the Station.
- **Keep recordings on the Station’s internal storage.** The Controller can browse, preview, download or delete clips remotely. Only a manual download saves a copy on the Controller. Cat Cam does not archive recordings in the cloud.
- **Keep Local Recording running if the Controller disconnects.** The Station records until a manual stop, a timer expires, or storage or thermal limits require a safe stop. A lost connection alone does not end the recording.
- Offer optional timers of 5, 15, 30 or 60 minutes or a custom duration. The Station tracks the original stop time across camera switches and reconnects.
- **Split Local Recording when switching cameras.** Save the current clip, switch cameras and automatically start a new file on the selected camera. Each camera can use its own resolution. A short gap between clips is possible.

## Video Intercom

- Let an authorized Controller start Video Intercom automatically. Show the caller full screen on the Station, play their voice and return to monitoring when the call ends.
- **Record both voices during Video Intercom.** An active Local Recording keeps the Station camera view and combines room audio with the Controller’s voice. The Controller video appears on the Station display only. When the call ends or drops, keep recording the Station camera and microphone under the existing timer and safety limits.
- The Station plays the caller through its speaker while the Controller sees and hears the cats. No one at home needs to accept the call.
- Evaluate voice-only communication and push-to-talk where practical. Starting a call alone does not request a recording.

## Remote Management and Station Pairing

- Connect the single Station and Controller automatically during installation. Require no account sign-in, pairing codes or Station approval. Keep the authorization across calls, reboots, token refresh and outages. Limit access to that Controller and allow deliberate revocation at the Station.
- Provide Remote Management for supported camera selection, zoom, focus, exposure, flashlight, audio, display and recording settings. Show battery, temperature, storage, network health and diagnostic logs. Support service restart where Android permits.
- **Dedicate the Realme C53 to Cat Cam Station.** Plan for Android Device Owner provisioning and kiosk mode without root. A factory reset is acceptable if required for enrollment. Preserve any files the owner wants to keep before resetting.
- **Prioritize unattended recovery.** After reboot, return to reachable standby without local interaction. Keep kiosk mode awake. Exit locally by long press and confirmation without a PIN or recovery code. Anyone holding the phone can exit. Leave the Android screen lock choice to the owner.
- Include speaker and microphone settings, idle display behavior, brightness and connection recovery. Show only capabilities that the active lens and Android build support.
- Minimize heat, power use and hardware wear. Prefer hardware encoding. Handle network outages, process death and device reboot separately.

## Connectivity and cost

**Use Google Cloud for hosted services.** There is no fixed monthly budget. Prioritize reliable access and video quality, track costs and avoid unnecessary relay traffic. Keep recordings on the Station.

| Situation | Expected behavior |
| --- | --- |
| Internet goes down while recording | The Station continues recording and honors the original timer and safety limits. |
| Either phone lacks internet when a new session is requested | Show that setup is unavailable, even on shared Wi-Fi. Do not queue a call to start later. |
| Internet returns | Restore reachability, reconcile recording status and retry interrupted sessions that are still wanted. |

Continued Local Recording assumes the Station itself remains powered, healthy and running. An Android reboot interrupts capture. Recovery means returning to reachable standby. Test interrupted file handling separately.

## Boundaries

- No continuous cloud archive, automatic file upload, offline session setup or root requirement.
- Protect access to recordings and management actions even on home Wi-Fi. A device being nearby does not authorize it.
- Permission to consider a factory reset for deployment does not require one during development.
