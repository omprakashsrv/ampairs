# End-to-end scenarios

`ampairs_service/src/e2e` holds what a shop owner must be able to rely on: order → invoice → payment →
the other device sees it, and customers and products edited on several devices. Each scenario talks HTTP to the real application, running on a PostgreSQL
container built by the real migrations and thrown away afterwards.

```bash
./gradlew :ampairs_service:e2eTest   # about a minute, needs Docker
```

Only two settings differ from a development server: no reCAPTCHA and no request limits. The requests
have the shape the app sends; `SyncContractTest` guards that shape separately.

## Rules

- **A scenario fails:** the change is wrong. Fix the code.
- **Existing scenarios are not edited or removed** by whoever changes the code, human or agent. PR CI has a
  separate check for this, `End-to-end scenarios unchanged`. If a requirement really changed, the
  repository owner reviews that red check and merges anyway.
- **Adding scenarios is always welcome.** Put a new topic in a new file, so the check stays green. State
  the requirement in the test name, not the implementation.
