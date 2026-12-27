# Testing in the real app

Automated tests check the code in pieces. Here a person or an agent uses the real Android app, on an
emulator, against a real backend with an empty database.

## The parts

| Part | What it does |
|---|---|
| `scripts/test-backend.sh` | Starts this checkout's backend with its own empty database. Any phone number logs in with the code 123456. It cannot send messages and does not see your logins or the development database |
| `-PtestBackend=<address>` | Builds the debug app for that backend. Phones normally log in through Firebase; this build uses the backend's code instead. Release builds ignore it |
| `.claude/skills/factory-test` | The tester: takes a pull request labelled `agent:test`, uses the app, posts one result |

## By hand

```bash
scripts/test-backend.sh start
```

In `ampairs-app`, with the emulator running:

```bash
./gradlew :androidApp:installDebug -PtestBackend=http://10.0.2.2:8099
```

`installDebug` installs on every connected device, so disconnect your own phone first. `down` and `up` imitate
an outage; `stop` deletes everything.

## Setting up the tester on a Mac

It needs what the [local builder needs](software-factory.md#running-it-on-your-own-computer), plus the Android
emulator. Allow about 16 GB of memory for the emulator, the backend and a build together.

1. Install the emulator and create the device. On an Intel Mac, use `x86_64` instead of `arm64-v8a`.

   ```bash
   sdkmanager "emulator" "platform-tools" "system-images;android-36;google_apis;arm64-v8a"
   ```
   ```bash
   avdmanager create avd -n ampairs-test -k "system-images;android-36;google_apis;arm64-v8a" -d pixel_7
   ```

   Use this device for nothing else. The tester deletes the app on it.

2. Give the tester its own copies. They can be in any folder.

   ```bash
   for repo in ampairs ampairs-app; do git clone https://github.com/omprakashsrv/$repo.git ~/factory/tester/$repo; done
   ```

3. Start it, then type `/loop 10m /factory-test`.

   ```bash
   cd ~/factory/tester/ampairs && claude --add-dir ../ampairs-app --permission-mode auto
   ```

4. Create the label `agent:test` in both repositories. **This label is the switch**: while it exists, the
   builder asks for a test after a clean review. Delete it and the builder goes back to working without one.

   ```bash
   for repo in ampairs ampairs-app; do gh api repos/omprakashsrv/$repo/labels -f name=agent:test -f color=FBCA04 -f description="Try this in the real app"; done
   ```

The builder and reviewer can stay in the cloud. The tester only works while the Mac is awake; until then pull
requests wait with the label `agent:test`. To merge without a test, just merge.

## What it does not do yet

- iPhone, desktop and web. Android only.
- Firebase login, push notifications, Google Play payments, printers and the camera: these need real services
  or hardware.
- A daily test of `main`, and opening issues. First its results have to prove reliable.
