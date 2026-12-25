# Product

<!-- impeccable:product-schema 1 -->

## Platform

web

## Users

- **Maker and analyst**: accountants who close a period. They upload the bank statement and the ledger export, start the reconciliation, propose matches for what is left and correct mistakes. They work at a desk for hours, with hundreds of rows.
- **Checker**: the second person. Decides on proposals and signs off. Comes for a few minutes, often between other work, also on a phone.
- **Auditor**, and the guest of the public demo: reads everything and changes nothing. Wants proof: who did what, when, and was the log changed.
- **Admin**: all of it, and the matching rules.
- **Operator**: runs the platform. Belongs to no organization and sees no payment, only totals and the state of the services.

## Product Purpose

Compares bank statements with the books of a company. It shows what is matched, what is open and why, lets two people decide, and proves every step. Success: at the end of the period every row is matched or explained, and a second person has signed it.

## Positioning

Rules match what is certain. A language model on the own machine proposes the rest and can never book anything. Every proposal needs a second person.

## Operating Context

A desk with a large screen at the end of the month, next to the bank's own page and a spreadsheet. Names of companies are long and come from banks, in capitals and cut off. Amounts look like 1,234,567.89 BRL. A run can have hundreds of open rows.

## Capabilities and Constraints

- An amount is text from the backend to the screen, never a rounded number.
- One organization never sees anything of another one, also no total.
- Only measured numbers, with the time when they were measured. What nobody measures is called "not measured here", never 0.
- Nothing is loaded from another host: fonts, scripts and pictures come from the build.
- Terms: reconciliation, match, proposal, difference, open item, settle, sign off, bank and ledger. In English.
- `tour/tour.mjs` and `e2e/` find controls by role and name, so these names stay.

## Brand Commitments

The name FinOps Reconciliation. No other fixed parts.

## Evidence on Hand

Sample data in `demo/` and real public payments in `samples/`. There are no customers, no testimonials and no logos to show.

## Product Principles

1. First what needs a person, then what is done.
2. A number always leads to the rows behind it.
3. Say why: a reason for every open item, every proposal and every error, and what to do next.
4. Both sides of a payment are next to each other, bank and ledger.
5. Honest before complete: old, missing and guessed values look different from measured ones.

## Accessibility & Inclusion

WCAG 2.2 AA. Everything works with the keyboard and a screen reader, in light and dark, at 200% zoom and at the width of a phone. Colour is never the only sign.
