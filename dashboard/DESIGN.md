---
name: FinOps Reconciliation
description: Bank on the left, ledger on the right, and a line that says how they belong together
colors:
  shell: "oklch(0.31 0.045 210)"
  shell-active: "oklch(0.41 0.05 208)"
  shell-ink: "oklch(0.97 0.012 200)"
  background: "oklch(0.985 0.004 200)"
  card: "oklch(1 0 0)"
  foreground: "oklch(0.25 0.025 215)"
  muted-foreground: "oklch(0.46 0.025 215)"
  muted: "oklch(0.95 0.012 205)"
  border: "oklch(0.89 0.012 210)"
  input: "oklch(0.6 0.02 212)"
  primary: "oklch(0.45 0.085 212)"
  primary-hover: "oklch(0.39 0.08 212)"
  join: "oklch(0.58 0.07 208)"
  todo: "oklch(0.47 0.115 55)"
  todo-soft: "oklch(0.95 0.045 75)"
  bad: "oklch(0.47 0.17 27)"
  bad-soft: "oklch(0.955 0.025 25)"
typography:
  display: { fontFamily: "Archivo Variable, ui-sans-serif, sans-serif", fontSize: "3rem", fontWeight: 700, lineHeight: 1.1 }
  headline: { fontFamily: "Archivo Variable, ui-sans-serif, sans-serif", fontSize: "1.625rem", fontWeight: 700, lineHeight: 1.25 }
  title: { fontFamily: "Archivo Variable, ui-sans-serif, sans-serif", fontSize: "17px", fontWeight: 600, lineHeight: 1.5 }
  body: { fontFamily: "Archivo Variable, ui-sans-serif, sans-serif", fontSize: "15px", fontWeight: 400, lineHeight: 1.5, fontFeature: "tnum" }
  label: { fontFamily: "Archivo Variable, ui-sans-serif, sans-serif", fontSize: "13px", fontWeight: 500, lineHeight: 1.4 }
rounded: { sm: "4px", md: "6px", lg: "8px", xl: "12px" }
spacing: { row: "6px", entry: "10px", sheet: "20px", section: "28px" }
components:
  button-primary: { backgroundColor: "{colors.primary}", textColor: "{colors.card}", rounded: "{rounded.lg}", padding: "6px 14px", height: "40px" }
  button-primary-hover: { backgroundColor: "{colors.primary-hover}" }
  badge-todo: { backgroundColor: "{colors.todo-soft}", textColor: "{colors.todo}", rounded: "{rounded.md}", padding: "2px 8px" }
  badge-done: { backgroundColor: "{colors.muted}", textColor: "{colors.foreground}", rounded: "{rounded.md}", padding: "2px 8px" }
---

# Design System: FinOps Reconciliation

The values above are those of the light colours. `src/index.css` is where they are used and has the dark ones too.

## Overview

**Creative North Star: "Two sides"**

A reconciliation compares two columns, so the screen shows two columns: bank left, ledger right. The line between them carries the meaning. It is solid if two entries are matched, dashed if the match waits for a person, and an open end if there is no partner. The same line leads through the timeline of a run and through the path of a file on the page System.

Everything else stays out of the way: one face, one colour for actions, standard controls. An accountant works here for hours, a checker comes for two minutes with a phone.

**Key Characteristics:**
- Pairs stand next to each other, on a phone below each other with the line at the left.
- Long lists are dense tables with one line for each row.
- Colour means that a person is needed. What is done is quiet.

## Colors

Petrol for the frame and for actions, amber for what waits, red only for what is broken.

- **Shell** (`shell`): the bar at the top, the tabs of a phone, the page before the login.
- **Primary** (`primary`): buttons that do the main thing, and links.
- **Join** (`join`): the line and the points of a match, and the matched part of a bar.
- **Todo** (`todo`, `todo-soft`): proposals, overdue items, everything that waits for a person.
- **Bad** (`bad`, `bad-soft`): errors, a service that does not answer, a firing alert.

**The Needs a Person Rule.** Amber appears only where somebody has to do something. Is nothing to do, there is no amber on the page.

**The Outgoing Money Rule.** A negative amount is no error and is not red. The minus sign says it.

## Typography

**All text:** Archivo (SIL Open Font License), from the build and never from another host. Numbers have equal widths, so amounts stand below each other, and the zero has no slash.

- **Display** (700, 48px, on a phone 36px): only on the page before the login.
- **Headline** (700, 26px): the title of a page, one for each page. A period stands below it in 18px.
- **Title** (600, 17px): the parts of a page.
- **Body** (400, 15px): everything else. Names and amounts in a pair have 600.
- **Label** (500, 13px): heads of tables and the word on the line. Nothing is smaller, except the tabs of a phone (12px).

## Layout

Content up to 1320px wide. 28px between the parts of a page, 10px between a title and its sheet. From 1180px the menu stands in the bar, below that behind a button. Below 768px four tabs are at the bottom, sheets go to the edges, and the rows of a table become two lines: name and amount, then the rest.

## Elevation & Depth

Flat. A sheet has a line of 1px around it and no shadow. Only what lies above the page has one: a dialog (`0 12px 40px rgb(0 0 0 / 0.3)`) and a panel (`0 12px 32px rgb(0 0 0 / 0.25)`).

## Shapes

Sheets 12px, buttons and fields 8px, badges 6px. Round is only the point of a match and a number that counts.

## Components

- **Two sides** (`components/finops/Sides.tsx`): the signature. One payment for three invoices has one point left and three right. Names are never cut off, they wrap.
- **Table** (`DataTable` in `components/ui.tsx`): for open items, files, transactions and the audit log. Each column says what becomes of it on a phone.
- **Buttons:** primary, secondary with a line, danger, quiet. 40px high, 44px on a touch screen. One primary button in a group.
- **Loading, empty, error:** grey rows where the content will be; a sentence that says what will appear here; what went wrong, with "Try again".
- **State of a service:** a round point for healthy, a square for broken, a ring for not measured or not known yet. The word always stands next to it.

## Do's and Don'ts

### Do:
- **Do** show both sides wherever a match is shown.
- **Do** write the time next to a measured number, and "not measured here" if there is none. If somebody measures it but has not answered yet, write "not known yet".
- **Do** keep the focus visible: 2px in `primary`, 2px away.

### Don't:
- **Don't** use amber or red for decoration.
- **Don't** put a sheet into a sheet.
- **Don't** cut off a name or an amount with dots.
- **Don't** show a number without a way to the rows behind it, except on the page System.
