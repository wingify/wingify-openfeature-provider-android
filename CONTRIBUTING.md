## Contributing to Wingify FME Android OpenFeature Provider

We love your input! We want to make contributing to this project as easy and transparent as possible, whether it's:

- Reporting a bug
- Discussing the current state of the code
- Submitting a fix
- Proposing new features

### We Use [Github Flow](https://guides.github.com/introduction/flow/index.html), So All Code Changes Happen Through Pull Requests

Pull requests are the best way to propose changes to the codebase (we use [Github Flow](https://guides.github.com/introduction/flow/index.html)). We actively welcome your pull requests:

1. Fork the repo and create your branch from `master`.
2. If you've added code that should be tested, add tests.
3. Ensure the test suite passes.
4. Make sure your code lints.
5. Open a pull request!

### Any contributions you make will be under the Apache 2.0 Software License

When you submit code changes, your submissions are understood to be under the same [Apache 2.0 License](http://www.apache.org/licenses/LICENSE-2.0) that covers the project. Feel free to contact the maintainers if that's a concern.

### Report bugs using GitHub issues

We use GitHub issues to track public bugs. Report a bug by [opening a new issue](https://github.com/wingify/wingify-fme-android-openfeature-sdk/issues); it's that easy!

**Note**: Write bug reports with detail, background, and sample code

**Great Bug Reports** tend to have:

- A quick summary and/or background
- Steps to reproduce
  - Be specific!
  - Give sample code if you can.
- What you expected would happen
- What actually happens
- Notes (possibly including why you think this might be happening, or stuff you tried that didn't work)

### Cutting a release (maintainers)

Same flow as `vwo-fme-android-sdk`. Automated publish is GitHub Actions on the public GitHub repo; Stash (`origin`) is internal only. The `github` remote is `git@github.com:wingify/wingify-fme-android-openfeature-sdk.git` — create that repo under the `wingify` org if it does not exist, then copy the FME Android SDK secrets and the `release` environment.

1. On `master`, set `VERSION_NAME` (and `VERSION_CODE`) in `gradle.properties`.
2. Add a `## [X.Y.Z] - YYYY-MM-DD` section to `CHANGELOG.md`. The workflow fails without it.
3. Merge to `master`. Push `master` **and** the tag to GitHub (the `github` remote):
   ```bash
   git tag vX.Y.Z
   git push github master
   git push github vX.Y.Z
   ```
4. GitHub → Actions → **Maven Central Release** → Run workflow from `master` with tag `vX.Y.Z`.
5. Publish the USER_MANAGED draft at https://central.sonatype.com/publishing/deployments

Local dry-run (does not upload): `./gradlew verifyArtifacts`

GitHub repo secrets (and the `release` environment) must include: `MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD`, `SIGNING_SECRET_KEY`, `SIGNING_PASSWORD`, `SLACK_NOTIFICATIONS_BOT_TOKEN`. Reuse the FME Android SDK values.

Laptop publish uses `local.properties` (`mavenCentralUsername`, `mavenCentralPassword`, `signing.keyId`, `signing.password`, `signing.secretKeyRingFile`) instead of in-memory CI keys.

### License

By contributing, you agree that your contributions will be licensed under its Apache 2.0 License.
