# PU850 client session checks

The matching controller must implement form login, authenticated HTTP and WebSocket requests, session inspection and logout. Older firmware that returns a legacy text response to login cannot connect. The controller still uses HTTP and WS. Keep it on a trusted isolated network.

The app reads public device status and language before prompting. It posts the password in the form body and retains only a device-bound bearer in activity memory. A transport reconnect checks the existing session at `GET /auth`. Disconnect, account changes, address changes and activity teardown clear local state and attempt server logout. A lost network clears the local session without sending its bearer onto another network. The controller expires any unreachable session.

## Host transport check

Run from the repository root with a JDK 11 or later. This test needs neither an Android SDK nor a controller. All connections go to a temporary loopback HTTP server.

```sh
javac --release 11 -d build/host-tests app/src/main/java/com/pandcaspian/indicator/utils/DeviceSession.java tests/DeviceSessionTest.java
java -cp build/host-tests com.pandcaspian.indicator.utils.DeviceSessionTest
```

## Device acceptance checklist

- On a test controller, check startup and cancellation in English and Persian. Confirm a password containing spaces and form punctuation reaches the intended address. Verify hiding, showing and clearing the field.
- Confirm incorrect credentials, throttling and an unavailable controller produce distinct feedback. A cancelled login must stay cancelled.
- Confirm that a read-only user can read power and weight. Try an executable user's tare, display, receipt, report and download controls. Verify manager-only clock updates.
- Expire or revoke a session. Verify HTTP 401 and socket close 1008 both remove prior account data and prompt once. Confirm a single forbidden action leaves the valid session intact.
- Interrupt a socket and reconnect. Verify the app checks the session before reopening the socket. Change users and controller addresses during delayed requests, then check that old responses cannot update the new screen.
- Disconnect and inspect server session removal. Verify the Internet clock probe receives no PU headers. Use synthetic data for captured evidence.
