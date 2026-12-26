# Needs a human

These are future evidence gates, not authorization to recruit, record, test on
roads, enroll a person, buy services, sign, or release. Obtain separate explicit
authorization before any activity outside generated or licensed offline fixtures.

- [x] Verify GitHub's Linux and Windows matrix. [Run](https://github.com/Vedant-Sood/floodlights/actions/runs/50270461084)
- [ ] Obtain independently labeled, consented representative data from authorized sources for later evaluation. This handoff does not authorize new walking or road recordings.
- [ ] Arrange a separately authorized, supervised accessibility evaluation of announcements and controls. This handoff does not authorize participant outreach.
- [ ] Configure Google Maps Platform when online directions are implemented.
- [ ] Measure alert-to-earcon latency with real audio output on Windows and Linux.
- [ ] Benchmark the hazard loop and validate recall and false alert rates on the reference laptop.
- [ ] Check license provenance for the Windows-only pypiwin32 metadata shim, whose published package declares UNKNOWN.

## Android checks with a person

Indoors or in a closed, flat space with someone beside the walker; never on a road.

- Measure a pace, then compare spoken paces with a tape measure for a chair, table and stool at several distances.
- Try spoken commands with people first. Computer voices are now mostly understood through the phone microphone in a quiet room, Indian ones least. Recordings of people need their consent and any approval that applies.
- Then give every spoken command in a quiet and a noisy place, with several voices and accents, using the volume button and a headset.
- Ask for the bathroom, hallway, kitchen and bedroom in a real home.
- Read real signs and pages in different light, and try Find with a cup, phone and bag.
- With TalkBack on, mute the phone, and separately remove its English voice: every warning and every notice about limited sensing should still be read out.
- Try headphones, Bluetooth and a phone call during a warning, and check that the five quick vibrations can be told from the others.
- Go through every page with TalkBack, including the pace setup and the object list.
- Follow a short planned route in a park, leave it on purpose and return.
- Choose the clip-on camera and its connection, then measure picture delay before using it for alerts.

## Phase 2 controlled checks

- Test audio output, interruption, sensor recovery, screen readers and microphone commands on both target desktops before supervised trials.
- Check keyring behavior and consent, including incorrect matches and deletion, using expressly authorized inputs only.
- Review map provider terms and costs, then test walking responses and GPS drift with an authorized account and a supervised stationary setup.

## M12 measurements

- Obtain explicit consent and a supervised stationary setup. Record paired
  constant-frame-rate video and 16 kHz audio on one clock. Keep subjects,
  sessions and locations disjoint across development, calibration and
  held-out evaluation. Store outside the repository.
- Independently label onset, warning deadline, severity and where possible
  closest approach and geometry. Freeze labels before selection. Include
  controlled negative clips, obstructions, camera loss and difficult scenes
  from EVALUATION.md. Align an independent microphone with physical event
  onset and actual speaker output to measure delivered latency.
- Static calibration needs authorized representative calibration clips.
  Never calibrate or approve model precision using the generated fixtures.

## M13 deployment checks

- Use the [desktop guide](USER_GUIDE.md) with NVDA on Windows and Orca on
  Linux. Check keyboard startup, error recovery, spoken calibration guidance,
  interruption and shutdown. Record where an assistant is still needed.
- Verify the installed program with actual camera, headset, system voice,
  device switching and output loss. Time cold start and critical audio
  under concurrent activity. Verify no active sensing survives shutdown.
- Review signing, Windows dependency license notices, OS-level offline behavior
  and third-party redistribution before wider distribution. The CI build is
  for project testing. There is no phone or release validation.
- See [mobile port requirements](MOBILE_PORT.md) before testing a phone
  implementation. New OS permissions and tactile output need direct tests.

## Android device gates

- [ ] Review the [Android milestone checklist](ANDROID_READINESS.md) and the
  [stationary supervised protocol](../mobile/android/README.md). Verify
  permissions/revocation, camera and microphone source changes, loss/recovery,
  suspend/resume and accessible states on each intended budget phone. Keep the
  cane or guide dog and supervisor present; do not test on roads.
- [ ] Once warning output exists, independently measure actual delivered audio
  latency and missed delivery for phone speaker, wired/Bluetooth routes, focus
  loss, calls and route changes. Test haptic perception rather than trusting
  a successful API call. The diagnostic APK currently has no alert output.
- [ ] Once the complete workload exists, record revision, APK/model hashes,
  phone/OS/provider, thermal state, battery drain and peak RAM, including an
  idle baseline and sustained concurrent workload. Review accessibility with
  authorized screen-reader users in a separate supervised session.
