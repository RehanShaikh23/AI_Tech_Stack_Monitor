"""Daily orchestration for the self-monitoring public GitHub repository."""
import datetime as dt
import html
import json
import os
from pathlib import Path
import re
import sys
import time
from urllib import request, error, parse
from xml.etree import ElementTree as ET
from zoneinfo import ZoneInfo

BASE = "http://127.0.0.1:8080/api/v1"
CATALOG = "https://openrouter.ai/api/v1/models"
CHAT = "https://openrouter.ai/api/v1/chat/completions"
RELEASES = {
    "spring boot": "spring-projects/spring-boot",
    "spring security": "spring-projects/spring-security",
    "spring ai": "spring-projects/spring-ai",
    "hibernate": "hibernate/hibernate-orm",
    "react": "react/react",
    "aws sdk java v2": "aws/aws-sdk-java-v2",
}
TAGS = {
    "openjdk": ("openjdk/jdk21u", r"jdk-(21\.0\.\d+(?:\.\d+)?)-ga"),
    "mysql": ("mysql/mysql-server", r"mysql-(8\.4\.\d+(?:\.\d+)?)"),
    "docker": ("docker/cli", r"v(\d+\.\d+\.\d+)"),
}
IST = ZoneInfo("Asia/Kolkata")


class NoRedirect(request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


class Unavailable(Exception):
    """Do not print provider response bodies, tokens or webhook URLs."""


def call(url, payload=None, headers=None, *, attempts=3, timeout=25, raw=False):
    data = None if payload is None else json.dumps(payload).encode()
    req = request.Request(url, data=data, headers={"User-Agent": "stack-monitor/1",
                          "Content-Type": "application/json", **(headers or {})})
    for attempt in range(attempts):
        try:
            with request.build_opener(NoRedirect).open(req, timeout=timeout) as response:
                body = response.read(10_000_001)
                if len(body) > 10_000_000:
                    raise Unavailable("Response exceeds size limit")
                return body if raw else json.loads(body)
        except error.HTTPError as exc:
            if exc.code != 429 and exc.code < 500:
                raise Unavailable(f"HTTP {exc.code}") from None
        except (OSError, ValueError):
            pass
        if attempt + 1 < attempts:
            time.sleep(2 ** attempt)
    raise Unavailable("Timeout, transient error or invalid response") from None


def api(path, body=None, attempts=1):
    return call(BASE + path, body, {"X-Agent-Api-Key": os.environ["AGENT_API_KEY"]},
                attempts=attempts, timeout=150)


def update(tech, version, url, notes, date, **extra):
    return dict(technology=tech, releaseVersion=version, sourceUrl=url,
                releaseNotes=(notes or "")[:32000], publishedAt=date, **extra)


def github_release(tech, repo):
    rows = call(f"https://api.github.com/repos/{repo}/releases?per_page=30",
                headers={"Authorization": "Bearer " + os.environ["GITHUB_TOKEN"]})
    for row in rows:
        match = re.fullmatch(r"v?(\d+(?:\.\d+){1,3}(?:\.Final)?)", row["tag_name"])
        if match and not row["draft"] and not row["prerelease"] and row.get("published_at"):
            return update(tech, match[1], row["html_url"], row.get("body"), row["published_at"])
    return None


def atom(tech, repo, pattern):
    body = call(f"https://github.com/{repo}/tags.atom", raw=True)
    if b"<!DOCTYPE" in body.upper():
        raise Unavailable("Unsafe XML")
    for entry in ET.fromstring(body).findall("{*}entry"):
        link = entry.find("{*}link").get("href")
        tag = parse.unquote(link.rsplit("/", 1)[-1])
        match = re.fullmatch(pattern, tag)
        if match and link.startswith(f"https://github.com/{repo}/"):
            return update(tech, match[1], link, entry.findtext("{*}title"), entry.findtext("{*}updated"))
    return None


def osv(inventory):
    for start in range(0, len(inventory), 100):
        batch = inventory[start:start + 100]
        for _ in range(10):
            rows = call("https://api.osv.dev/v1/querybatch", {"queries": batch})["results"]
            following = []
            for query, row in zip(batch, rows, strict=True):
                if row.get("next_page_token"):
                    following.append(dict(query, page_token=row["next_page_token"]))
                for hit in row.get("vulns", []):
                    ident = parse.quote(hit["id"], safe="")
                    detail = call("https://api.osv.dev/v1/vulns/" + ident)
                    if detail.get("withdrawn"):
                        continue
                    for affected in detail.get("affected", []):
                        package = affected.get("package", {})
                        ranges = affected.get("ranges", [])
                        if (any(package.get(k) != v for k, v in query["package"].items())
                                or query["version"] not in affected.get("versions", [])
                                or len(ranges) != 1 or ranges[0]["type"] not in ("ECOSYSTEM", "SEMVER")):
                            continue
                        events = ranges[0]["events"]
                        if len(events) != 2 or "introduced" not in events[0]:
                            continue
                        fixed = events[1].get("fixed", "")
                        if re.fullmatch(r"\d+(?:\.\d+){1,3}(?:\.Final)?", fixed):
                            yield update(package["name"], fixed, "https://osv.dev/vulnerability/" + ident,
                                         detail.get("details") or detail.get("summary"), detail.get("published")
                                         or detail["modified"], affectedVersion=query["version"])
            if not following:
                break
            batch = following
        else:
            raise Unavailable("OSV exceeded page budget")


def free_gemini(models):
    for row in models:
        slug = row.get("id", "")
        price = row.get("pricing", {})
        if (re.fullmatch(r"google/gemini-[a-z0-9.-]+:free", slug)
                and "structured_outputs" in row.get("supported_parameters", [])
                and all(re.fullmatch(r"0(?:\.0+)?", str(price.get(field, "")))
                        for field in ("prompt", "completion", "request"))):
            return slug
    return None


def openrouter_body(slug, prompt):
    if not re.fullmatch(r"google/gemini-[a-z0-9.-]+:free", slug):
        raise ValueError("Only explicit free Gemini variants are allowed")
    schema = dict(prompt["generationConfig"]["responseJsonSchema"], additionalProperties=False)
    return {"model": slug, "temperature": 0, "max_tokens": 900,
            "provider": {"require_parameters": True, "allow_fallbacks": False,
                         "max_price": {"prompt": 0, "completion": 0, "request": 0}},
            "response_format": {"type": "json_schema", "json_schema": {
                "name": "grounded_release", "strict": True, "schema": schema}},
            "messages": [{"role": "system", "content": prompt["systemInstruction"]["parts"][0]["text"]},
                         {"role": "user", "content": prompt["contents"][0]["parts"][0]["text"]}]}


def analyze(match, model):
    prompt = match["geminiRequest"]
    source = json.loads(prompt["contents"][0]["parts"][0]["text"])
    fallback = {"focus": "MAINTENANCE", "evidenceQuote": "",
                "reasonSummary": source["reasons"]["MAINTENANCE"]}
    if model and os.getenv("OPENROUTER_API_KEY"):
        try:
            response = call(CHAT, openrouter_body(model, prompt),
                            {"Authorization": "Bearer " + os.environ["OPENROUTER_API_KEY"]}, timeout=60)
            choice = response["choices"][0]
            if choice["finish_reason"] == "stop":
                result = json.loads(choice["message"]["content"])
                if (isinstance(result, dict) and result.keys() == fallback.keys()
                        and result["reasonSummary"] == source["reasons"][result["focus"]]
                        and result["evidenceQuote"] in source["update"]["releaseNotes"]):
                    return result, True
        except (Unavailable, KeyError, IndexError, TypeError, ValueError):
            pass
    return fallback, False


def scan():
    owner, repo = os.environ["GITHUB_REPOSITORY"].split("/")
    projects = api("/projects")
    if not projects:
        projects = [api("/projects", {"name": repo, "githubOwner": owner, "githubRepo": repo, "defaultBranch": "main"})]
    if len(projects) != 1 or projects[0]["githubOwner"] != owner or projects[0]["githubRepo"] != repo:
        raise ValueError("Unexpected project in restored state")
    path = f"/projects/{projects[0]['id']}"
    failures = []
    candidates = []

    def collect(label, operation):
        try:
            return operation()
        except (Unavailable, KeyError, ValueError, IndexError, ET.ParseError, TypeError, AttributeError) as exc:
            failures.append(label)
            cause = str(exc) if isinstance(exc, Unavailable) else type(exc).__name__
            print(f"::warning::{label} incomplete ({cause})")
            return None

    inventory = api(path + "/inventory")
    collect("OSV", lambda: candidates.extend(osv(inventory)))
    for tech, repo_name in RELEASES.items():
        candidates.append(collect(tech, lambda: github_release(tech, repo_name)))
    for tech, (repo_name, pattern) in TAGS.items():
        candidates.append(collect(tech, lambda: atom(tech, repo_name, pattern)))
    model = collect("OpenRouter catalog", lambda: free_gemini(call(CATALOG)["data"]))
    if not model:
        print("No eligible free Gemini variant. Paid inference disabled.")
    elif not os.getenv("OPENROUTER_API_KEY"):
        print("Free variant found, but no OpenRouter credential is configured.")
    unique = {}
    for item in filter(None, candidates):
        unique.setdefault((item["technology"], item["releaseVersion"]), item)
    if not unique:
        raise Unavailable("No release sources could be evaluated")
    values = list(unique.values())
    new = []
    for i in range(0, len(values), 100):
        new.extend(api("/updates/filter-new", values[i:i+100]))
    # Reconcile known versions as well. prepare-context removes already reviewed file paths.
    fresh = {(item["technology"], item["releaseVersion"]) for item in new}
    ai_count = 0
    for item in new + [v for k, v in unique.items() if k not in fresh]:
        context = collect(item["technology"], lambda: api(path + "/prepare-context", item))
        if not context or not context["relevant"]:
            continue
        for match in context["matchedFiles"]:
            analysis, used = analyze(match, model)
            try:
                result = api(path + "/recommendations", {"contextToken": match["contextToken"], "analysis": analysis})
            except Unavailable as exc:
                if not used or str(exc) != "HTTP 422":
                    raise
                analysis, used = analyze(match, None)
                result = api(path + "/recommendations", {"contextToken": match["contextToken"], "analysis": analysis})
            ai_count += int(used and result["created"])
    report = api(path + "/daily-report")
    day = dt.datetime.now(IST).date().isoformat()
    if not report["shouldSendEmail"]:
        report["subject"] = f"{repo} | Daily scan | {day}"
        report["htmlBody"] = ("<html><body style='font:16px Arial;color:#172638'><h2>Daily stack review</h2>"
                              f"<p>{html.escape(repo)} · {day}</p><p>No new recommendations were recorded "
                              f"from {len(unique)} release candidates.</p></body></html>")
    mode = os.environ.get("MODE", "daily")
    if mode != "daily":
        report["subject"] = "[TEST] " + report["subject"]
    note = (f"OpenRouter Gemini analyses: {ai_count}. Remaining items use verified rules." if ai_count else
            "Rule-based review. No Gemini output was used.")
    if failures:
        note += " Incomplete checks: " + html.escape(", ".join(sorted(set(failures)))) + "."
    footer = f"<p style='font:13px Arial;color:#475569;text-align:center'>{note}</p>"
    report["htmlBody"] = report["htmlBody"].replace("</body>", footer + "</body>")
    report.update(reportDate=day, mode=mode, checked=len(unique), geminiAnalyses=ai_count)
    print(f"Scanned {len(unique)} releases, {len(new)} unseen, {report['relevantCount']} recommendations, "
          f"{ai_count} Gemini analyses, {len(failures)} incomplete checks.")
    return report


def deliver():
    url = os.environ["MAKE_WEBHOOK_URL"]
    if not re.fullmatch(r"https://hook\.us2\.make\.com/[a-zA-Z0-9_-]+", url):
        raise ValueError("Expected a US2 Make webhook")
    report = json.loads(Path("target/report.json").read_text(encoding="utf-8"))
    call(url, report, {"x-make-apikey": os.environ["MAKE_WEBHOOK_KEY"]}, attempts=1, raw=True)
    print("Authenticated report accepted by Make. Check Make history for Gmail delivery.")


if __name__ == "__main__":
    if sys.argv[1:] == ["scan"]:
        Path("target/report.json").write_text(json.dumps(scan()), encoding="utf-8")
    elif sys.argv[1:] == ["deliver"]:
        deliver()
    else:
        raise SystemExit("Specify scan or deliver")
