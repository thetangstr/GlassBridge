# Maintaining GlassBridge

GlassBridge starts as a maintainer-led community project. The initial maintainer
is the personal repository owner, `@thetangstr`, verified through the authenticated
GitHub account. Contributors
keep credit for their work; a contribution
does not automatically grant write, release, or signing access.

## Pull request review

1. Contributors fork the repository, create a focused branch, and open a pull
   request against `main`. Drafts and questions are welcome.
2. GitHub Actions builds both apps, runs host checks and lint, and checks the
   production/test boundary. A green check is required, but is not hardware
   acceptance.
3. The maintainer reviews behavior, tests, privacy, attribution and UX. AI review
   can help find defects and summarize evidence; the maintainer remains
   accountable for approval and merging. No review bot is configured yet.
4. Camera, audio, transport, caption timing and Gemini handoff changes need
   relevant device evidence. A contributor without hardware can submit a draft;
   the maintainer can perform the hardware validation before merging.
5. Merge focused, reviewed changes with a squash commit. Do not automatically
   merge dependency updates or PRs that affect device behavior.

The initial maintainer reviews outside contributions. A second trusted human
maintainer should review changes authored by the owner. Until one is appointed,
owner-authored PRs must still pass CI and record their review, validation and any
limitations; identify this as a sole-maintainer review rather than independent
approval. An AI review does not constitute independent human approval.

## Repository settings

The public repository is `thetangstr/GlassBridge`. Initial configuration requires
PRs and the `build` check on `main`, applies protections to the administrator,
blocks force-push/deletion, and disables automatic merging. Private vulnerability
reporting, secret scanning/push protection and dependency alerts are enabled.
The remaining bullets describe the ongoing maintenance policy.

- Set `main` as the default branch. Require PRs and the successful `build` check
  from **Build and host checks**. Disable force pushes and deletion of `main`.
  After the first remote run, select the actual check from GitHub's settings.
- While there is only one maintainer, require PRs and checks but do not require
  an approval that the PR author cannot provide. External PRs still require
  maintainer review under this policy; leave automatic merging disabled.
- Confirm `.github/CODEOWNERS` names the repository's maintainer, including
  ownership of that file and workflows. Code owners require repository write
  access. Once a second maintainer can review owner-authored changes, require
  one human approval and code-owner approval, and dismiss stale approvals.
- Enable private vulnerability reporting, secret scanning/push protection and
  dependency alerts where available. Use the configured GitHub private vulnerability-reporting route.
- Run fork PR checks with a read-only token and no release credentials. Do not
  use `pull_request_target` to build untrusted PR code. Require manual approval
  for any workflow that can sign or publish a release.
- Use Issues for reproducible bugs and scoped proposals. Mark suitable work
  `good first issue` or `help wanted`, and keep a visible v1 milestone.

## Releases and access

Only maintainers publish releases, after the [release gate](docs/RELEASING.md).
Protect release signing material outside Git. Maintain a stable signing identity
so users can update without uninstalling their configured apps. Do not give a
contributor signing access merely because their PR was accepted.

Distribute a matched phone/glasses APK pair through a tagged GitHub Release, with
checksums, signing-certificate fingerprints, setup instructions, exact tested
versions, limitations and a changelog. CI artifacts and scenario APKs are not
end-user releases. A fork must use its own signing identity and clearly identify
its changes; official signing keys are never shared with forks.

Promote reliable contributors to component reviewers first. Grant write/release
access separately when needed. Broader assistant support can use the same review
process after the Gemini baseline is reliable; it must not weaken that baseline.

## Behavior and reporting

Follow the [code of conduct](CODE_OF_CONDUCT.md). Report ordinary bugs publicly
with private details removed. Follow [SECURITY.md](SECURITY.md) for sensitive
reports. There is no promised response-time SLA; maintainers should acknowledge
reports and state when they cannot reproduce a problem or need hardware help.

References: [GitHub code owners](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/about-code-owners),
[protected branches](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches),
and [releases](https://docs.github.com/en/repositories/releasing-projects-on-github/about-releases).
