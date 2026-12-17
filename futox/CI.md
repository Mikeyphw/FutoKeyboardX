# Development and full qualification

Fast pull-request CI runs source tests and the shared APK build. Recovery runs
the same gates plus the selected isolated instrumentation scenarios. Neither
workflow reports the required merge-qualification check.

Run recovery from the candidate branch:

```sh
gh workflow run futox-ci.yml --repo Mikeyphw/FutoKeyboardX --ref feature/futox-o01 -f mode=recovery -f recovery_run=49859944816
```

Full qualification uses `futox-qualification.yml` and publishes
`FutoKeyboardX required CI` only after all existing full gates succeed. A manual
dispatch is supported once GitHub has registered the workflow on the default
branch. Until then, dispatch by pushing the exact candidate commit to a fresh
`qualification/**` branch (no checkout or source transformation):

```sh
git fetch origin feature/futox-o01
sha=$(git rev-parse FETCH_HEAD)
git push origin "$sha:refs/heads/qualification/futox-o01-$sha"
```

Do not replace the required check with the development aggregate or allow
skipped full qualification to satisfy branch protection. Verify the required
check configuration before merging. Keep qualification separate from fast PR
cancellation; a new commit requires its own full result.
