# Architecture rules as tests

`ampairs_service/src/test/kotlin/com/ampairs/architecture/ArchitectureRulesTest.kt` checks every module
against the rules in `.claude/rules/` and the [offline-sync contract](offline-sync-contract.md).

```bash
./gradlew :ampairs_service:test
```

| Rule | Checks |
|---|---|
| 01-timestamps | No class uses `LocalDateTime` |
| 02-dto-isolation | Endpoints do not accept or return JPA entities, including inside generics |
| 04-api-response | Endpoints return `ApiResponse`, except file downloads |
| 05-multi-tenancy | Classes in a `service` package do not set the tenant |
| 06-data-access | A repository is only used inside its own module |
| 08-module-boundaries | Entities extend `BaseDomain` or `OwnableBaseDomain` |
| offline-sync-contract | `/sync` endpoints have the canonical parameters, body and return type |

## Tolerated violations

Violations that existed when a rule was introduced are listed in
`ampairs_service/src/test/resources/archunit/`; `stored.rules` maps each rule to its file. Listed ones
pass, new ones fail. The lists should only shrink.

- **The test reports a violation:** change the code. Do not add it to the list. If the code is right and
  the rule is wrong, that is a decision for the repository owner.
- **You fixed a listed violation, or renamed or moved listed code:** the list is out of date and the
  test says so. Refresh it and commit the result:

  ```bash
  ./gradlew :ampairs_service:test -PupdateArchRules
  ```

  This removes fixed entries but never adds new ones to an existing rule. After a rename, update the
  entry by hand.
- **You added a rule:** run the same command once to record its existing violations.

## Coverage

PR CI also requires tests for 60% of the code lines a PR adds or edits. PRs with fewer than 10 such lines
always pass.
