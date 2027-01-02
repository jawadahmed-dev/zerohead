#!/usr/bin/env bash
# Runs the Mac job of a test run again, on a Blacksmith Mac, when GitHub had no Mac for it.
# Only `.github/workflows/mac-retry.yml` runs it, after the first attempt.
#
#   scripts/mac-retry.sh <run id> <workflow id> <workflow name> <branch>
#
# GitHub gives up on a job that waited 15 minutes for a machine. Such a job has no runner and no steps.
# A job that ran and failed has both and is never run again. The workflows pick the Blacksmith Mac
# themselves, when github-actions[bot] started a later attempt.
# Needs `gh`, GH_TOKEN (actions: write) and GITHUB_REPOSITORY.
set -euo pipefail

usage='usage: scripts/mac-retry.sh <run id> <workflow id> <workflow name> <branch>'
run="${1:?$usage}" workflow="${2:?$usage}" name="${3:?$usage}" branch="${4:?$usage}"
api="repos/$GITHUB_REPOSITORY/actions"

# One line per job that did not succeed: "waited" or "other", its ID and its name.
bad="$(gh api --paginate "$api/runs/$run/attempts/1/jobs?per_page=100" --jq '
  .jobs[] | select(.conclusion != "success" and .conclusion != "skipped" and .conclusion != "neutral")
  | [(if (.runner_id // 0) == 0 and (.steps | length) == 0 and any(.labels[]; startswith("macos-")) then "waited" else "other" end), .id, .name]
  | @tsv')"
waited="$(grep '^waited' <<<"$bad" || true)"

if [ -z "$waited" ]; then
  echo "No job was left without a Mac. Nothing to run again."
  exit 0
fi

# These two cancel an older run of their branch, and a run started again would cancel the newer one.
case "$name" in
  Mobile | Tests)
    newest="$(gh api --method GET "$api/workflows/$workflow/runs" -f branch="$branch" -F per_page=1 --jq '.workflow_runs[0].id')"
    if [ "$newest" != "$run" ]; then
      echo "A newer run of this branch takes its place. Nothing is run again."
      exit 0
    fi
    ;;
esac

if grep -q '^other' <<<"$bad"; then
  # GitHub runs either all failed jobs again or a single one, so what really failed stays as it is.
  IFS=$'\t' read -r _ id job <<<"$waited"
  echo "Other jobs failed too. Only this one is run again: $job"
  gh api --method POST "$api/jobs/$id/rerun" >/dev/null
else
  echo "GitHub had no Mac for these jobs; they are run again on Blacksmith:"
  cut -f3 <<<"$waited" | sed 's/^/  /'
  gh api --method POST "$api/runs/$run/rerun-failed-jobs" >/dev/null
fi
