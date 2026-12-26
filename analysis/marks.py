"""Joins the marks that a person pressed in the app (Made or Missed) with the shots from the video."""

LONGEST_WAIT_MS = 10_000


def match_marks(releases_ms, marks):
    """Which shot every mark belongs to: the last one released before it.

    releases_ms: release times, sorted. marks: table with t_ms and made.
    Returns a list with the index of the shot for each mark, or None. When two marks fall on one shot, the first
    keeps it, because the second is more likely to belong to a shot that the program did not find.
    """
    used, out = set(), []
    for t in marks["t_ms"]:
        before = [i for i, r in enumerate(releases_ms) if r <= t]
        i = before[-1] if before else None
        if i is None or i in used or t - releases_ms[i] > LONGEST_WAIT_MS:
            out.append(None)
        else:
            used.add(i)
            out.append(i)
    return out


def use_marks(shots, marks):
    """Puts the marks in the column made. The video keeps its own answer in made_video."""
    marks = marks.sort_values("t_ms").reset_index(drop=True)
    shots = shots.copy()
    shots["made_video"] = shots["made"]
    given = match_marks(shots["release_t_ms"].tolist(), marks)
    for i, made in zip(given, marks["made"]):
        if i is not None:
            shots.loc[shots.index[i], "made"] = int(made)
    return shots, sum(i is not None for i in given)
