# AI_Tech_Stack_Monitor

A Java 21 service for daily software release reviews. GitHub Actions starts Spring and MySQL on a temporary runner, scans this public repository and queues the digest for Make. Make sends the HTML through Gmail at **08:00 Asia/Kolkata**. The scan only reads repository data.

## Hosted daily workflow

The [workflow](.github/workflows/monitor.yml) is scheduled for 00:17 IST to leave time for GitHub queue delays. No public backend, PAT or always-on computer is required. [The runner](scripts/monitor.py) samples the latest stable release from each configured feed, checks supported dependencies against OSV, and asks Spring for verified evidence. Make receives a report only, with no API keys or signed context tokens in the body.

- In Actions, select **Daily stack monitor → Run workflow** on main. **dry-run** scans without sending, **test** submits a labeled report from a clean database and **daily** restores and updates the production history. Test and dry-run never modify production history.
- **initial-test** sends a labeled first digest and checkpoints those claims to avoid repeating them in the first daily report. **verify-history** checks the restored database without updating it or sending mail.
- A daily scan with no new recommendations sends a short status email with no repeated alert cards. A missed GitHub run or late webhook can delay delivery. Check both Actions and Make history. [GitHub can suspend scheduled workflows after 60 days of public repository inactivity](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#schedule).
- Set `OPENROUTER_API_KEY` in Actions secrets. The runner prefers [GLM-5.3 (free)](https://openrouter.ai/z-ai/glm-5.3:free) for software analysis. It checks the live catalog and can retry another approved free variant. Every request has zero price ceilings. Daily reports label any rule-based fallback. Isolated tests require at least one recommendation and verified AI text on every card.
- The workflow is for this public project only. The monitor-state artifact stores a MySQL backup of public scan data for 30 days and is readable by users with repository read access. Keep private data out of the hosted workflow. The webhook address, key and Gmail recipient are never included in the artifact.

See the [Make delivery setup](docs/make-com-setup.md) for the three Actions secrets, scenario mappings, test modes and recovery.

## Email design

[Preview the daily report in light and dark themes](docs/assets/mail-preview.png). The [email layout](src/main/resources/mail/review.html) shows the scan date, coverage and priorities, including on days with no new recommendations. Each [recommendation](src/main/resources/mail/recommendation.html) leads with an action, links to the reviewed file when a GitHub commit and line are available, and compares the current and proposed code. The runner adds source failures and model attribution before it queues the report.

The illustration is a static, public [PNG](docs/assets/stack-layers.png) rendered from [the original SVG](docs/assets/stack-layers.svg). All information remains available with images disabled. The templates use inline styles and presentation tables with optional small-screen and dark theme rules. Mail clients can apply their own colors.

## Start locally

Prerequisites are Docker with Compose v2, a GitHub fine-grained token and a shell. Java 21 and Maven 3.9 are needed only for a native build. The HTTP examples use Bash, curl and jq. On Windows run the examples in Git Bash with jq installed.

1. In GitHub select only the repositories to monitor and grant **Contents read-only** and **Metadata read-only**. See [GitHub Contents](https://docs.github.com/en/rest/repos/contents) and [Code Search](https://docs.github.com/en/rest/search/search). A project needs a supported manifest at the selected branch. An empty or README-only repository has no verifiable dependencies.
2. Copy `.env.example` to `.env`. Fill in DB_PASS, MYSQL_ROOT_PASSWORD, AGENT_API_KEY, CONTEXT_SIGNING_KEY and GITHUB_TOKEN. Generate four independent random values for the first four, for example with `openssl rand -hex 32` separately. The root password stays in the MySQL service. The signing key stays with the backend and must match across replicas. Rotating it invalidates pending contexts. The example DB_URL connects to the internal Compose service. Never commit .env.
3. Start the stack from this folder. The application waits for MySQL, applies [the Flyway migration](src/main/resources/db/migration/V1__init_tech_monitor.sql), and checks entity mappings at startup.

```bash
docker compose config --quiet
docker compose up --build -d --wait
curl -fsS http://localhost:8080/actuator/health
```

Expect `{"status":"UP"}`. Only loopback port 8080 is published by default. Run `docker compose down` to stop while preserving the named database volume. Changing a password in .env does not change the password of an existing database user. Rotate the user credential in MySQL as well.

To run natively, supply DB_URL, DB_USER, DB_PASS, AGENT_API_KEY, CONTEXT_SIGNING_KEY and GITHUB_TOKEN in the process environment, with DB_URL pointing to an existing empty MySQL 8.4 schema and a schema-scoped account. Maven does not load .env. Use `mvn spring-boot:run`.

## Exercise the API

Use an isolated database for this walkthrough. Choose a repository accessible to the token with a committed package.json containing an exact older React version, for example `{"dependencies":{"react":"18.3.1"}}`. A lockfile with the installed version also works. The example uses a historical release as input. No email or model call is made in this walkthrough.

```bash
set -euo pipefail
base=http://localhost:8080/api/v1
read -rsp "Agent key " AGENT_API_KEY; echo
read -rp "GitHub owner " owner
read -rp "GitHub repository " repo
read -rp "Branch " branch
auth=(-H "X-Agent-Api-Key: $AGENT_API_KEY" -H "Content-Type: application/json")
project=$(jq -nc --arg o "$owner" --arg r "$repo" --arg b "$branch" \
  '{name:$r,githubOwner:$o,githubRepo:$r,defaultBranch:$b}')
id=$(curl -fsS "${auth[@]}" -X POST "$base/projects" -d "$project" | jq -er .id)
curl -fsS "${auth[@]}" "$base/projects" | jq .
p="$base/projects/$id"
curl -fsS "${auth[@]}" "$p/inventory" | jq .

update='{"technology":"react","releaseVersion":"19.0.0","sourceUrl":"https://github.com/facebook/react/releases/tag/v19.0.0","releaseNotes":"","publishedAt":"2024-12-05T00:00:00Z"}'
curl -fsS "${auth[@]}" "$base/updates/filter-new" -d "[$update,$update]" | jq .
context=$(curl -fsS "${auth[@]}" "$p/prepare-context" -d "$update")
echo "$context" | jq '{relevant,reason,currentVersion,files:[.matchedFiles[]?.filePath]}'
token=$(echo "$context" | jq -er '.matchedFiles[0].contextToken')
payload=$(jq -nc --arg token "$token" '{contextToken:$token,analysis:{
  focus:"MAINTENANCE",evidenceQuote:"",
  reasonSummary:"Compare this pinned version with the new release before planning an upgrade."}}')
rid=$(curl -fsS "${auth[@]}" "$p/recommendations" -d "$payload" | jq -er .id)
curl -fsS "${auth[@]}" "$p/recommendations" -d "$payload" | jq -e '.created == false'
curl -fsS "${auth[@]}" "$base/updates/filter-new" -d "[$update]" | jq -e 'length == 0'
curl -fsS "${auth[@]}" -X PATCH "$base/recommendations/$rid/status" \
  -d '{"status":"ACKNOWLEDGED"}' | jq .
hdr=$(mktemp)
curl -fsS "${auth[@]}" -D "$hdr" "$p/daily-report" | jq '{shouldSendEmail,subject,relevantCount,htmlBody}'
reportId=$(awk 'tolower($1)=="x-report-id:" {gsub(/\r/,"",$2); print $2}' "$hdr")
curl -fsS "${auth[@]}" "$p/daily-report" | jq -e '.shouldSendEmail == false'
```

New projects return HTTP 201. If the project already exists, get the ID from GET projects instead. For an unused technology, expect `relevant: false` and stop before extracting the token. The first report claims every pending item, including the example. Only after actual delivery, acknowledge the saved ID. Do not mark a dry run as delivered.

```bash
curl -fsS "${auth[@]}" -X POST "$p/reports/$reportId/delivered" -o /dev/null -w '%{http_code}\n'
```

Valid lifecycle states after creation are ACKNOWLEDGED, IN_PROGRESS, APPLIED and IGNORED. Status changes do not requeue a recommendation. Error responses use problem JSON. Check 401 for a missing or incorrect key, 400 for invalid JSON/fields, 404 for a missing project, 409 for a duplicate project or conflicting source, 422 for invalid evidence/manifest and 502 for incomplete GitHub reads.

## Connect Make

Follow [the scenario guide](docs/make-com-setup.md). The hosted runner calls Spring over loopback and sends the report outbound to Make. It never exposes the Spring API. Use a fixed review mailbox and protect scenario history. For a separate self-hosted API, restrict access to trusted users. The agent key authorizes access to all registered projects.

For end-to-end verification, run one supported project with one known older version, inspect its matched file and verified OpenRouter recommendation, and confirm the first message in the approved mailbox. Check the delivery log and run the same input again. No second message should be sent. Use the following read-only query inside the MySQL container to review outcomes.

```bash
docker compose exec mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u "$MYSQL_USER" tech_monitor -e "SELECT id,project_id,report_date,total_updates_found,relevant_recommendations,email_sent FROM report_logs ORDER BY id DESC LIMIT 20"'
```

## Reliability and scope

- The global key is SHA-256 of `technology.trim().toLowerCase(Locale.ROOT) + ":" + releaseVersion.trim()`. A filter call is read-only. Only a validated recommendation commits a release. Project locking, a database upsert and the unique project/release/path prefix enforce idempotency. For a new project or newly affected file replay the release directly to prepare-context. Paths sharing their first 200 characters collide under the requested MySQL constraint. Distinct impacts in the same file share a single recommendation per release.
- Every completed context check increments the project's distinct release count for the Indian calendar day, including irrelevant results. The count excludes global filter hits that were never scanned. GET daily-report has side effects by contract. Do not prefetch or cache it. is_emailed records reservation, while report_logs.email_sent records the delivery acknowledgement. Investigate nonempty unconfirmed snapshots before retrying a message.
- Only GitHub HTTPS GETs are performed. Files come from the tree of a single commit, with optional verified import lines from [code search](https://docs.github.com/en/rest/search/search). Search permissions or indexing can limit supplemental evidence. A failed manifest fetch never means the project is unaffected. Manifest size is capped at 4,000,000 bytes and the default file count is 40. A truncated tree fails the scan. Timeouts, attempt limits and the manifest limit are configurable in [.env.example](.env.example).
- Maven analysis covers explicit parent, dependency and plugin versions and properties defined in the same POM. It does not execute builds or resolve remote BOMs. npm ranges alone are insufficient. Lockfile v1–v3 and pinned declarations are supported. Dockerfile analysis reads FROM tags, not deployed digests. An image tag is a declared reference, not proof of which patch a running container contains. Review image variants and regenerate package locks with the package manager. Treat all suggested edits as candidates. Check compatibility and image availability before deployment.
- OpenRouter generates an ecosystem-specific review step and selects a supporting excerpt when the release notes allow it. Spring restricts that step to a review vocabulary and checks quoted text against the signed release. The backend rejects unknown fields, unsupported excerpts and mismatched signed contexts. It computes versions, locations, code changes and migration instructions itself. Input feed facts are trusted only to the extent of the configured source. No claim of compatibility or independent vulnerability confirmation is made.
- Use verified TLS for remote MySQL connections, restrict database permissions to the application schema, encrypt backups and define retention for stored snippets and email snapshots. The Compose JDBC settings are intended for local testing. Spring Boot 3.5.16 honors the requested 3.x constraint. [Open-source maintenance for this line has ended](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/). Arrange supported patches before production deployment or plan an upgrade to a supported line.

## Verify the build

```bash
mvn clean verify
```

The unit tests cover all parsers, input normalization, bounded GitHub reads and safe report rendering. With Docker available, Testcontainers starts a disposable MySQL 8.4 database, runs Flyway and exercises the HTTP contract, signing and concurrent digest claims. The integration class skips when Docker is unavailable. Check for zero skipped tests before promoting a build.
