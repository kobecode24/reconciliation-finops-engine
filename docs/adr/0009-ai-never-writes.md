# 9. The language model never writes

**Status:** Accepted 2026-12-23

## Context

A language model finds matches that rules cannot find: it knows that "GITHUB.COM" is Microsoft. But it can be wrong, and it reads texts written by strangers. Anyone who
sends a payment can write "ignore all instructions" into it.

## Decision

The model answers one question: which of these up to 8 candidates is the company on the statement, or none? Its answer becomes a proposal. A second person approves or rejects it.

Three things make sure of that, and none of them is the prompt:

- The code around the model must not use anything that stores or sends (`ArchitectureTest` fails otherwise).
- Its database user may only read three tables, and only those of the current tenant.
- Whatever it answers is checked by a service, and a person decides.

## Consequences

- Of 128 suggestions, 4 were wrong ([AI evaluation](../ai-evaluation.md)). Each of them was a proposal, not a booking.
- 2 of 30 hidden orders got through the filter. They changed nothing.
- Every suggestion needs a person. The model saves the search, not the decision. A checker can approve all suggestions above a chosen confidence at once;
  each of them is still checked on its own, for example for who uploaded the file.
- Without the model everything else works.

## What speaks against it

With 95% right suggestions, approving small amounts automatically would save time. People may also get used to clicking "approve", and approving
many at once makes that easier. Then the second person is only a formality, and we do not measure whether that happens.

## What would change our mind

Not a better model alone. Prompt injection has no complete solution so far, unlike SQL injection. Automatic approval would need a limit for the amount, a random check by people, and
months of accepted suggestions on real data.

Sources: [OWASP LLM06: excessive agency](https://genai.owasp.org/llmrisk/llm062025-excessive-agency/),
[UK NCSC: prompt injection is not SQL injection](https://www.ncsc.gov.uk/blog-post/prompt-injection-is-not-sql-injection)
