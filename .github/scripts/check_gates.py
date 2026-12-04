#!/usr/bin/env python3
"""Credential-free structural check for nen/gates.json.

Mirrors what nen 0.31 accepts for this file, so a bad edit fails in CI instead
of at `nen pr ready` after it reaches the base branch. It is a mirror, not the
authority: nen's own loader is. Standard library only; exit 0 = valid, 1 = not.
Keys starting with "$" are metadata and are ignored at every level.
"""
import json
import re
import sys

APPROVAL_POLICIES = ("required", "review-round-only")
ROOT_KEYS = {
    "version", "reviewers", "approval_policy", "default_approvers",
    "base_reviewers", "delivery", "checks", "round_policy", "round_quorum",
    "dependabot_carve_out",
}
REVIEWER_KEYS = {
    "name", "kind", "login_pattern", "review_check_pattern",
    "round_check_pattern", "enrolment_check_pattern", "bounded_policy_exempt",
    "approves_when_posted_at_head", "delivery_holistic_pass",
}
PATTERN_KEYS = {"pattern", "ignoreCase"}
DELIVERY_KEYS = {"author_pattern", "head_ref_prefixes", "labels"}
CHECKS_KEYS = {"excluded"}
ROUND_POLICY_KEYS = {"stallMinutes", "minRounds", "maxRounds"}
QUORUM_KEYS = {"any_of", "minimum"}
CARVE_OUT_KEYS = {"author_pattern", "satisfied_by_context"}

errors = []


def err(where, msg):
    errors.append(f"{where}: {msg}")


def is_int(v):
    return isinstance(v, int) and not isinstance(v, bool)


def is_str_list(v):
    return isinstance(v, list) and all(isinstance(x, str) for x in v)


def keys_of(obj, allowed, where):
    if not isinstance(obj, dict):
        err(where, "must be an object")
        return False
    for k in obj:
        if not k.startswith("$") and k not in allowed:
            err(where, f"unknown key {k!r}")
    return True


def pattern(obj, where):
    if not keys_of(obj, PATTERN_KEYS, where):
        return
    p = obj.get("pattern")
    if not isinstance(p, str) or not p:
        err(where, "pattern must be a non-empty string")
    else:
        try:
            re.compile(p)
        except re.error as e:
            err(where, f"pattern does not compile: {e}")
    if not isinstance(obj.get("ignoreCase"), bool):
        err(where, "ignoreCase must be a boolean")


def main(path):
    try:
        with open(path, encoding="utf-8") as f:
            g = json.load(f)
    except (OSError, ValueError) as e:
        print(f"{path}: cannot read as JSON: {e}")
        return 1
    if not keys_of(g, ROOT_KEYS, "root"):
        print("\n".join(errors))
        return 1

    if g.get("version") != 1 or not is_int(g.get("version")):
        err("version", "must be the integer 1")

    names = []
    revs = g.get("reviewers")
    if not isinstance(revs, list) or not revs:
        err("reviewers", "must be a non-empty array")
        revs = []
    for i, r in enumerate(revs):
        w = f"reviewers[{i}]"
        if not keys_of(r, REVIEWER_KEYS, w):
            continue
        n = r.get("name")
        if not isinstance(n, str) or not n:
            err(w, "name must be a non-empty string")
        elif n in names:
            err(w, f"duplicate name {n!r}")
        else:
            names.append(n)
        if "kind" in r and r["kind"] not in ("bot", "human"):
            err(w, "kind must be 'bot' or 'human'")
        if "login_pattern" not in r:
            err(w, "login_pattern is required")
        for k in ("login_pattern", "review_check_pattern",
                  "round_check_pattern", "enrolment_check_pattern"):
            if k in r:
                pattern(r[k], f"{w}.{k}")
        for k in ("bounded_policy_exempt", "approves_when_posted_at_head",
                  "delivery_holistic_pass"):
            if k in r and not isinstance(r[k], bool):
                err(w, f"{k} must be a boolean")

    policy = g.get("approval_policy")
    if policy not in APPROVAL_POLICIES:
        err("approval_policy", f"must be one of {', '.join(APPROVAL_POLICIES)}")
    approvers = g.get("default_approvers")
    if not is_str_list(approvers):
        err("default_approvers", "must be an array of strings")
    elif not approvers and policy == "required":
        err("default_approvers", "must be non-empty when approval_policy is 'required'")

    base = g.get("base_reviewers")
    if not is_str_list(base):
        err("base_reviewers", "must be an array of strings")
    else:
        for n in base:
            if n not in names:
                err("base_reviewers", f"{n!r} is not a declared reviewer")

    d = g.get("delivery")
    if keys_of(d, DELIVERY_KEYS, "delivery"):
        if "author_pattern" in d:
            pattern(d["author_pattern"], "delivery.author_pattern")
        for k in ("head_ref_prefixes", "labels"):
            if k in d and not is_str_list(d[k]):
                err(f"delivery.{k}", "must be an array of strings")

    c = g.get("checks")
    if c is not None and keys_of(c, CHECKS_KEYS, "checks"):
        if "excluded" in c and not isinstance(c["excluded"], list):
            err("checks.excluded", "must be an array")

    rp = g.get("round_policy")
    if rp is not None and keys_of(rp, ROUND_POLICY_KEYS, "round_policy"):
        for k in ROUND_POLICY_KEYS:
            if k in rp and (not is_int(rp[k]) or rp[k] < 0):
                err(f"round_policy.{k}", "must be a non-negative integer")
        lo, hi = rp.get("minRounds"), rp.get("maxRounds")
        if is_int(lo) and is_int(hi) and lo > hi:
            err("round_policy", "minRounds must not exceed maxRounds")

    q = g.get("round_quorum")
    if q is not None and keys_of(q, QUORUM_KEYS, "round_quorum"):
        any_of = q.get("any_of")
        if not is_str_list(any_of) or not any_of:
            err("round_quorum.any_of", "must be a non-empty array of strings")
        else:
            if len(set(any_of)) != len(any_of):
                err("round_quorum.any_of", "must not repeat a name")
            for n in any_of:
                if n not in names:
                    err("round_quorum.any_of", f"{n!r} is not a declared reviewer")
        m = q.get("minimum")
        if not is_int(m) or m < 1 or (is_str_list(any_of) and m > len(any_of)):
            err("round_quorum.minimum", "must be an integer from 1 to the size of any_of")

    co = g.get("dependabot_carve_out")
    if co is not None and keys_of(co, CARVE_OUT_KEYS, "dependabot_carve_out"):
        if "author_pattern" in co:
            pattern(co["author_pattern"], "dependabot_carve_out.author_pattern")
        sat = co.get("satisfied_by_context")
        if not is_str_list(sat) or not sat:
            err("dependabot_carve_out.satisfied_by_context", "must be a non-empty array of strings")

    if errors:
        print(f"{path}: {len(errors)} structural problem(s)")
        print("\n".join(f"  {e}" for e in errors))
        return 1
    print(f"{path}: valid JSON and structure")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "nen/gates.json"))
