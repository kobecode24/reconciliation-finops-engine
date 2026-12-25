# Where real data could come from

We looked for organizations that publish their bank account and also their books, both real and from two separate sources.
We took the accounts of the political parties of Brazil (TSE), and for the AI also payments that both payer and receiver reported to the election authority of the USA (FEC).
We found nobody who publishes the bank account **and** the books of a normal company, and no other source where both sides, the way to them and a clear licence come together.

Looked at on 2026-12-25. The words in the table:

- **[S]**: opened at the source. **[R]**: only read in search results, so it can be wrong.
- "not looked at": we do not know it.
- "robots.txt" says which addresses of a site programs may open.
- Level: **1** both sides are real and separate, **one side** only one of them was found. A question mark means that no file was opened.

## All candidates

### Both sides, or a hope for it

| Candidate | Publisher | Years | Rows | Which sides | Licence | Private persons | Format | Level | What became of it |
|---|---|---|---|---|---|---|---|---|---|
| [Accounts of the parties of Brazil](https://dadosabertos.tse.jus.br/dataset/prestacao-de-contas-partidarias-2025) | Tribunal Superior Eleitoral (TSE) | statements 2019 to 2025 and books 2022 to 2025 opened [S], the portal lists 2014 to 2026 [R] | 5,938,090 in the statements of all seven years. 2025: 694,902 bank, 720,742 books [S] | statements from the banks, books from the parties [S] | Creative Commons Attribution, no version named [S]. The page with the terms of use answers 403 | yes, dropped [S] | CSV in ZIP [S] | **1** [S] | **used** for [six small months](real-pairs/README.md) and the [large case](real-volume/tse/README.md) |
| [Accounts of the candidates of Brazil](https://dadosabertos.tse.jus.br/dataset/prestacao-de-contas-eleitorais-2024) | TSE | 2020 to 2026 [R] | not looked at | statements and books [R] | Creative Commons Attribution [R] | yes: a candidate is a person | CSV in ZIP [R] | 1? | not used, because of the persons |
| [Reports to the election authority of the USA](https://www.fec.gov/data/browse-data/?tab=bulk-data) | Federal Election Commission (FEC) | 2007 to 2024 used [S] | receipts with exactly one fitting payment: 150,933 in 2015 to 2024 [S] | the payer and the receiver report the same payment. No bank, no common number [S] | names of committees may be used, names of individual contributors may not be sold or used to ask for money [S] | yes, not taken [S] | text in ZIP [S] | **1**, but no bank [S] | **used** for the [cases of the AI](../docs/ai-evaluation.md) |
| [Town of Černošice](https://www.mestocernosice.cz/urad/informace-a-agendy-odboru/financni-odbor/bankovni-ucty/), Czech Republic | the town and its bank, Česká spořitelna | public since 2014 [S], the bank shows about 13 months [R] | not looked at | public expense account [S], invoices in CityVizor [R]. The town says it pays no company any other invoice [S] | none found for the rows of the bank [S] | not looked at | web page, the rows come from an interface [S] | 1? | not used: robots.txt of the bank forbids the address of the rows [S] |
| [Village of Běloky](https://www.obec-beloky.cz/deni-v-obci/aktuality/transparentni-ucet-obce-beloky-285cs.html), Czech Republic | the village and its bank, Komerční banka | since 2026-05-11 [R] | not looked at | all payments of the village [R], no list of invoices found | not looked at | not looked at | web page [R] | one side? | not used: no second side found |
| [Campaign of a Czech party, 2024](https://zpravy.udh.gov.cz) | the Czech authority for party finances (ÚDHPSH) | 2024 [R] | not looked at | movements of the account, and the accounting journal [R] | not looked at | not looked at | two separate PDF files [R] | 1? | not opened: the site was not allowed on our machines, and TSE was better |
| [Pirate party of Slovakia](https://ppsk.github.io/web2/transparence/) | the party | not looked at | not looked at | says that bank movements and books can be compared [R] | not looked at | not looked at | not looked at | 1? | not opened: our session was not allowed to attach the repository |
| [Pirate party in Prague, club of the city council](https://github.com/pirati-cz/KlubPraha) | the club | about 2015 [R] | not looked at | books [R], bank side not found | not looked at | not looked at | GnuCash [R] | one side? | not opened, as above |
| [Payments of the treasury of Ukraine](https://spending.gov.ua) | Ministry of Finance of Ukraine | not looked at | "nearly 242 million transactions" [R] | treasury payments, and contracts and acts of the offices [R] | none found in search results | not looked at | interface with JSON [R] | 1? | not opened: the site was not allowed on our machines |
| [Hack Club HCB](https://hcb.hackclub.com) | Hack Club | not looked at | not looked at | payer and receiver on the same platform [R] | not found. The page of the interface has no terms that can be read without running it [S], robots.txt allows access [S] | not looked at | JSON, CSV [R] | one source, not two | not used, no data opened |
| [Open Collective](https://opencollective.com) | OFiTech | not looked at | not looked at | payments and expenses on the same platform [R] | the [terms](https://opencollective.com/tos) allow applications to use the official interface, but any other republication needs a permission [S]. robots.txt only forbids the search [S] | not looked at | CSV, GraphQL [R] | one source, not two | not used: nothing of it could go into Git |
| [hledger project](https://hledger.org/finance) | the project | not looked at | not looked at | an export of Open Collective, and a journal that is made from it [R] | not looked at | not looked at | CSV, journal [R] | 2 [R] | not used: the second side is derived from the first |

### Only one side

| Candidate | Publisher | Years | Rows | Which side | Licence | Private persons | Format | What became of it |
|---|---|---|---|---|---|---|---|---|
| [Ministry of Finance of the Czech Republic](https://data.mf.gov.cz/katalog/cs/dataset/faktury-ministerstva-financi-cr) | the ministry | not looked at | not looked at | paid invoices with payment reference [R]. The central bank said in 2021 that it has no public accounts for state offices [R] | not looked at | not looked at | CSV, JSON, XLSX [R] | not used: no bank side |
| [Ministry of Defence of the Czech Republic](https://data.army.cz/cs/dataset/uhrazen%C3%A9-faktury) | the ministry | 2015 and others [R] | not looked at | paid invoices [R] | contradictory: ODbL, CC BY-SA and CC BY 4.0 on different pages [R] | not looked at | not looked at | not used: no bank side |
| [Bratislava](https://opendata.bratislava.sk/dataset/show/faktury-magistratu-hlavneho-mesta-sr-bratislava-od-roku-a), Slovakia | the city | from 2011 [R] | not looked at | invoices [R], no public expense account found | CC BY 4.0 for 2011 to 2020 [R] | not looked at | not looked at | not used: no bank side |
| [Blansko](https://www.blansko.cz/otevrena-data-ke-stazeni), Czech Republic | the town | not looked at | not looked at | invoices [R], no bank side found | not looked at | not looked at | CSV, 773 kB [R] | not used: no bank side |
| [Payments of public bodies in Slovenia](https://data.europa.eu/data/datasets/5587ff83c751df1f16a453bd) | named "Supervizor" in the results | data published since 2014 [R] | not looked at | payments [R], no second side found | not looked at | said to be left out [R] | not looked at | not used: no second side |
| [Spending over 25,000 pounds](https://www.gov.uk/government/publications/dhsc-spending-over-25000-september-2025) | Department of Health and Social Care, United Kingdom | every month, 2024 to 2026 seen [R] | not looked at | the payer [R]. No list of the hospitals that got the money found | Open Government Licence, for the payments on data.gov.uk [R] | not looked at | CSV [R] | not used: no second side |
| [Payments of Chicago](https://data.cityofchicago.org/d/s4vu-giwb) | City of Chicago, Department of Finance | from 1996, single payments only from 2022 [S] | 499,519, of these 120,353 sums of a year [S] | the payer [S] | no open licence. A notice is needed, the city can end the use for any reason, and the user pays for claims against the city [S] | yes, also in the names of insurance companies [S] | CSV, API [S] | used until 2026-12-25, then dropped because of the terms |
| [Vendor payments of San Francisco](https://data.sf.gov/d/n9pm-xkyq) | Controller of San Francisco | from fiscal year 2007 [S] | 8,301,926 [S] | the payer [S] | PDDL [S] | not looked at | CSV, API [S] | not used: no payment date, only the fiscal year. No rows downloaded |
| [Checkbook of Iowa](https://data.iowa.gov) | State of Iowa | not looked at | not looked at | the payer [R] | CC0 [R] | not looked at | not looked at | not used: robots.txt forbids the site to programs like ours [S]. We opened its start page and one search page before we had read that |
| [Checkbook L.A.](https://controllerdata.lacity.org) | Controller of Los Angeles | from 2006 [R] | about 6.5 million, says a third party [R] | the payer [R] | CC BY 4.0, says only a third party [R] | not looked at | CSV, API [R] | not opened |
| [Open Expenditures of Connecticut](https://data.ct.gov/d/ajdm-rvz7) | State of Connecticut | from 2011 [R] | about 6.2 million, says a third party [R] | the payer [R] | not specified [R] | some names removed [R] | CSV, API [R] | not opened, because of the licence |
| [eCheckbook of Austin](https://data.austintexas.gov/d/8c6z-qnmj) | City of Austin | not looked at | about 2.1 million [R] | the payer [R] | not specified, a third party says ODbL [R] | not looked at | CSV, API [R] | not opened, because of the licence |
| [Vendor payments of Vermont](https://data.vermont.gov/d/786x-sbp3) | State of Vermont | from 2008 [R] | about 2.6 million, says a third party [R] | the payer [R] | ODbL [R] | not looked at | CSV, API [R] | not opened |
| [Checkbook of Delaware](https://data.delaware.gov/d/5s6n-7hpx) | State of Delaware | not looked at | not looked at | the payer [R] | public domain [R] | not looked at | CSV, API [R] | not opened |
| [Cards of employees of Delaware](https://data.delaware.gov/d/nurt-5rqw) | State of Delaware | not looked at | not looked at | purchases with a card [R] | not found [R] | not looked at, card holders are possible | CSV, API [R] | not opened |
| [Purchase cards of Oklahoma](https://data.ok.gov/dataset/purchase-card-pcard-fiscal-year-2025) | State of Oklahoma | 2015 to 2025, not all years seen [R] | not looked at | purchases with a card [R] | not found [R] | not looked at, card holders are possible | CSV for each month [R] | only robots.txt was read |
| [Purchase cards of Washington DC](https://opendata.dc.gov/datasets/purchase-card-transactions) | Washington DC | not looked at | not looked at | purchases with a card [R] | not found [R] | not looked at | CSV, GeoJSON [R] | not opened |
| [Checkbook NYC](https://www.checkbooknyc.com) | Comptroller of New York City | not looked at | not looked at, up to 20,000 for each request [R] | the payer [R] | not found for the data, AGPL is only for the program [R] | not looked at | API [R] | not opened, because of the licence |
| [Expenses and cards of Brazil](https://portaldatransparencia.gov.br/download-de-dados) | Federal government of Brazil | not looked at | not looked at | the payer, and purchases with a card [R] | not found [R] | not looked at | CSV [R] | not opened, because of the licence |
| [XBANK](https://zenodo.org/records/23334922) | not named in the search results | 2022 to 2024 [R] | 91,547,558 [R] | bank: one row for client, day and category [R] | CC BY 4.0 [R] | clients are companies [R] | not looked at | not opened: probably sums and no transactions |
| Czech bank data "Berka", PKDD'99 (old address lisp.vse.cz/pkdd99) | Prague University of Economics and Business | 1993 to 1998 [R] | 1,056,320 [R] | bank [R] | none found from the authors [R] | yes, made anonymous [R] | text [R] | not used, because of the licence |

### Names only

| Candidate | Publisher | Rows | What | Licence | Private persons | Format | What became of it |
|---|---|---|---|---|---|---|---|
| [Register of legal entity identifiers](https://www.gleif.org/en/lei-data/gleif-golden-copy) | GLEIF | not counted here | several names of the same company. No payments, so the cases made with it are level 2 | CC0 1.0 [S] | not looked at | CSV in ZIP [S] | **used** for [cases of the AI](../docs/ai-evaluation.md) |

## Licence unclear, somebody would have to ask

| Source | What is unclear | Whom to ask |
|---|---|---|
| [Public accounts at Česká spořitelna](https://www.csas.cz/cs/transparentni-ucty) | May the rows of one town be downloaded by a program and published? robots.txt forbids the address, no licence found | the bank. Or the town of Černošice, podatelna@mestocernosice.cz: it could export its own statement and publish it |
| [TSE](https://dadosabertos.tse.jus.br/dataset/prestacao-de-contas-partidarias-2025) | Only a detail: which version of Creative Commons Attribution, and what the general terms say, because their page answers 403 | the court, estatistica@tse.jus.br, the address in their own readme |
| [Hack Club HCB](https://hcb.hackclub.com) | Is there a licence for the data of public organizations? | Hack Club, through its help pages |
| [Open Collective](https://opencollective.com/tos) | A permission would be needed to publish rows | the company behind it, OFiTech, as its terms say |
| [Ministry of Defence of the Czech Republic](https://data.army.cz/cs) | Which of the three licences counts | the ministry |
| Czech bank data "Berka" | Nobody names terms. The copies carry CC0 or MIT from the people who copied them | Prague University of Economics and Business |
| [Connecticut](https://data.ct.gov/d/ajdm-rvz7) | "No license information was provided" [R] | the open data portal of the state |
| [Austin](https://data.austintexas.gov/d/8c6z-qnmj) | Two different statements [R] | the open data portal of the city |
| [Los Angeles](https://controllerdata.lacity.org) | Only a third party names a licence [R] | the office of the Controller |

For Delaware (cards), Oklahoma, Washington DC, New York, the Portal da Transparência of Brazil, and Ukraine we found no licence in search results. We did not open their pages, so they may well have one.
