# ADR-0005: Exclusion may not depend on itself

Status: accepted

## Context

A permission is computed from relations and other permissions of the same object (`viewer + editor`) or of a related one (`parent->view`). Stored relationships can form circles: a folder can end up in itself, a group can contain a group that contains it. As long as rules only add people, the answer is still clear: somebody is in a set if there is a chain of reasons that starts at stored relationships.

Exclusion breaks that. With `view = viewer - hidden` and `hidden = parent->view`, two folders that contain each other can each be visible exactly if the other one is not. There is no answer, or there are two.

## Decision

- **The schema is refused** if a member excludes something that depends on that member again, directly or through any number of others. This is decided from the schema alone, before any relationship exists. (In logic programs this is called stratified negation.)
- **Circles without exclusion are allowed.** A permission that is met again while its own answer is being worked out counts as denied at that place. If there is a reason to grant it, there is also one without the detour, so nothing is lost.
- **A "no" that rests on such an assumption is not remembered** for the rest of the check. It is only true in that place. A "yes" is always final.
- **Operators are not mixed without parentheses.** `a + b - c` means different things to different people, so it is an error.
- **Exclusions are only checked for single objects.** "May everybody in `group:staff` view this?" has no answer from the group alone if one of its members may be banned. The schema shows which permissions depend on an exclusion, and the API refuses the question for them with `single_subject_needed`. Without an exclusion, "allowed" for a group means allowed for each of its members.
- **A limit is not a "no".** If an excluded part cannot be answered within the limits, the check fails, because the subject might be excluded. In a union, one certain "yes" is enough even if another part is too deep.

## How this is tested

A second evaluator in the tests computes the members of all sets by adding what follows until nothing changes, layer by layer. It shares no idea with the real one. Both must agree on random schemas with random, mostly circular relationships. The same test checks that small limits lead to the right answer or to an error, and that everybody in an allowed group is allowed.

## Consequences

- Some schemas that would be harmless with the stored relationships are refused, because they could be harmful with others.
- In unlucky graphs with many circles, sets are looked at more than once. The limit on looked-at sets bounds that.
