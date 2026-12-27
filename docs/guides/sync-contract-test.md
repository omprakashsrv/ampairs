# The recorded `/sync` contract

`ampairs_service/src/test/resources/contracts/sync.json` lists the exact JSON of every `/sync` endpoint:
field names, types, whether null is possible, and which request fields are required. `SyncContractTest`
derives it from the controllers with the application's own Jackson settings and fails when it differs.

The mobile app keeps a copy and tests its models against it, so both sides must agree on every field.

## When the test fails

You changed what goes over the wire. Phones update weeks after a deploy, so first check that an already
installed app keeps working:

| Change | Installed apps |
|---|---|
| Add a response field, or an optional request field | Fine |
| Add a required request field | **Break**: their pushes are rejected |
| Remove or rename a request field | **Lose data**: the old field is silently ignored |
| Remove or rename a response field | **Lose data**: the app reads its default instead |
| Change a type | **Break** |
| Add an enum value to a response | **Risky**: older apps do not know it |

If the change is safe, record it and commit the result:

```bash
./gradlew :ampairs_service:test -PupdateSyncContract
```

Then update the app's copy (`docs/sync-contract-test.md` in ampairs-app).
