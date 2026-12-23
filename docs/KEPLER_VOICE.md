# Kepler Voice for Android

Voice requires the 4.1 watch service, a bonded connection, firmware revision 4.1.0 or later, ATT MTU at least 175 and the exact six-byte v1 capability record. The watch enforces authenticated LE Secure Connections and owns the bond generation. A Bluetooth address alone cannot enable capture. No phone command starts the microphone.

## Try it

1. Install Kepler Voice Test. It has a separate app ID and settings. Only one app should connect to the watch at a time. Leave the regular app installed. For online interpretation install Kepler Voice Helper from **the same build**. A new CI run can have a different debug signature. Android may require removing both earlier test apps first, which erases local conversations and pairing.
2. On the lit watch clock tap lower left for Settings and lower left again to open Voice pairing. Pair within 30 seconds. Check that the numbers agree and confirm on the watch with the right button. An old unauthenticated pairing needs to be removed first. In the watch's Gadgetbridge settings open Voice and use the gear to enable it. Wait for Ready. Use Android companion pairing for Find phone. Allow notifications and set up media controls.
3. Leave Trial on. Press the right button for two seconds from the clock. Release, wait for REC, say “play music” or “check my battery”, pause briefly, then press again. Either left button cancels. Recording stops at eight seconds. Trial shows the proposal without calling an action. Hold an exchange to delete it.
4. Choose allowed actions, contacts and SIM before switching Trial off. Live runs commands immediately. Use only ordinary mobile numbers you trust, in full international format. Say “text Mia hello” with one exact alias. Only a local match can send. A misheard command can still send the wrong words. Android or the installer can deny SMS. Carrier fees apply. At most three parts go out. Submission and carrier acceptance are separate. Delivery remains unverified. Nothing opens a draft or retries a send.
5. Locking the phone limits Voice to local ring, music and battery. The other actions end there. A timer may be delayed by Android. Weather needs a recent cached forecast. Volume goes up to 60 percent. Notes and to-dos stay in Voice. Turn Voice off before removing the phone. The watch also has an offline disable switch.

English and German speech packs stay on the phone. English covers fixed commands, notes, to-dos, timers, volume and direct texts. German has fixed phrases. Custom phrases map to one fixed action. The default English vocabulary focuses on ring, music and battery. Custom phrases, extra unlocked actions and online interpretation use open dictation. Unknown words and negations block dispatch. Vosk confidence and silence thresholds are provisional. Speech recognition needs testing with the closed watch in quiet and street noise. The encrypted conversation defaults to seven days, with session-only and 30-day options. It holds at most 200 exchanges. Expired entries are removed on access. Forgetting the device clears its settings and local conversation. No raw audio is saved.

## Build and verification

Run tools/voice-models.sh before an Android build. It checks SHA-256 for both Apache 2.0 Vosk model archives. VOICE_MODEL_CACHE may point to a local archive directory. The two CI jobs do this automatically. Use a fresh numeric voiceRc project property for each test build. The voice-check workflow builds both debug APKs with one signing key, runs the Kepler tests and stores XML results. A build without the model files must never be distributed as Voice-ready.

On an Android build host with Java 21 run the mainline debug assemble, voicehelper debug assemble and mainline debug unit test tasks shown in .github/workflows/voice-check.yml. For the relay run python3 -m unittest inside tools/voice-relay. Check the APK signatures match and only the helper requests INTERNET.

VoiceStreamTest reads an actual three-second synthetic firmware trace and checks sequence, predictor, step index, odd tails, drain and CRC. VoicePolicyTest uses fake actions and a fake recipient. Never use a real contact for a test. Test Trial before Live, disconnect and re-pair, lock transitions, disabled actions, a missing SIM, denied permissions, interrupted speech and phone power saving. No device results are implied by host tests.

[Private interpreter setup](../tools/voice-relay/README.md)
