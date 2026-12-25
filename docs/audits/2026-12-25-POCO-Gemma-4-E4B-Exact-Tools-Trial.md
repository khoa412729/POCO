# POCO Local Intelligence: Gemma 4 E4B with tools that do the exact work (25 December 2026)

Research for phase 5, by Claude Code, 07:43 to 09:10 ICT (UTC+7). It ran in the cloud on the simulated phone of [24 December](2026-12-24-POCO-Gemma-4-E4B-Cloud-Trial.md). Nothing was loaded onto the phone and nothing was put into the product.

**Result: the tools repaired the exact work, but E4B still does not finish tasks across several apps reliably.** Sorting files went from 0 of 3 to 2 of 2. Across apps it finished 2 of 9 long runs and neither of 2 runs in short steps. The condition for loading E4B onto POCO is not met.

## Question

On 24 December three of the four kinds of failure were exact work: splitting a line, sorting, cutting a sentence. If the program does that part, does E4B finish the tasks across several apps?

## What changed

The model, its settings, the simulated phone and the scoring are those of 24 December. One answer is now cut at 600 tokens. The tools are new ([`exact_tools.cjs`](evidence/2026-12-25-gemma4-e4b-tools/exact_tools.cjs)):

- **`read_value`**: the model names a value and its kind (number, code, text, first sentence) and points at the line. The program takes the value out and keeps it under a name.
- **`{name}`** in a file, in typed text or in tapped keys stands for the kept value, so the model does not copy it.
- **`write_file`** can sort the lines.
- Errors say what is missing, for example where a sign is missing in a sum.

**Three new tasks**, written before E4B saw them: the battery capacity into a sum and a file, the total storage into a sum and a file, and the first sentence of a page's second paragraph.

**Two rounds.** Round 1 was stopped after 5 runs, because it showed three faults in the tools: a result below its sum was not found, `sort` prints without changing the file and nothing said so, and a line given in its own words was taken for the name of the next line. All three were repaired and every task was run again. The battery task had shown one of the faults, so it no longer counts as unseen. The storage task was added in its place.

## Results of round 2

| Task | 24 December | With the new tools |
|---|---|---|
| Read facts in Settings | 3 of 3 | 1 of 1 |
| One sum in the calculator | 3 of 3 | 1 of 1 |
| Sort five files and write an index | 0 of 3 | **2 of 2** |
| Web page: heading and first sentence | 0 of 3, sentence wrong | 0 of 3, now the heading is wrong |
| Web page: second paragraph (new) | | **2 of 2** |
| Several apps: Android version, sum, file | 0 of 3 | 1 of 3 |
| Several apps: battery capacity, sum, file (new) | | 1 of 3 |
| Several apps: total storage, sum, file (new, unseen) | | 0 of 3 |
| Several apps in short steps | 0 of 3 | 0 of 2 |

In round 1 the Android version and the second paragraph passed (1 of 1 each); files, the web page and the battery capacity failed.

**Which part of a line is the value?** E4B got 9 of 14 with the first wording of the kinds and 12 of 14 with the final one. On ten lines that had not been used to choose the wording it got 10 of 10. The repairs did not change this. The Android version is still wrong when asked as "version": E4B calls it a code and gets the build number.

## Where E4B failed

Of the 9 long runs across apps, 7 failed:

- **It chose the wrong value in 5.** Twice the build number for the Android version, three times the free space (194 GB) for the total (528 GB).
- **It put a wrong sum into the calculator in 6.** Each time it entered the numbers itself, mostly key by key as the task text suggests, and lost or invented some: `6+83` for 6500×6+83, `782×78+8` for 16×27+8. In all three runs that used `{name}`, the sum was typed exactly.
- **When the check of the format refused a wrong value, it made one up** to fit: `version=3`. This is lesson 8 of the [summary](2026-12-22-POCO-Local-Intelligence-Summary.md#what-to-carry-over-into-a-future-agent) again.

## What it means

1. Exact work belongs in the program. Files and sentences came right with the same model.
2. Choosing between two similar values stays with the model, and E4B is wrong too often there. A sum built on such a value is wrong however well it is typed.
3. **For the owner to decide** (the owner chose C on 25 December):
   - **A, proposed:** the program holds the steps of known tasks, and the local model only picks the task, fills in its words and answers short questions. That is what both E4B and Nano do well, and chains of steps (`job_run`) and saved processes already exist in AI Connector.
   - **B:** one more round in the cloud, in which the model can no longer tap digits one at a time and must choose between similar values on a line. It may repair the sums. The choice of the value is the harder half.
   - **C:** pause phase 5 until a better model fits on the phone.

## Limits

- The phone is simulated, and each task ran one to three times.
- The repairs after round 1 came from the same kinds of task. Only the storage task and the second paragraph were unseen by the tools.
- The machine was shared with an Android build and an emulator, so the times in `runs.json` are not comparable with those of 24 December.

## Evidence

[`evidence/2026-12-25-gemma4-e4b-tools/`](evidence/2026-12-25-gemma4-e4b-tools/): the tools, `test_tools.cjs` (21 tests without a model), `trial.cjs` for the runs, `kind_probe.cjs` for the value question, and `runs.json` with all 25 runs and the 62 answers. The model and its set-up are those of [`evidence/2026-12-24-gemma4-e4b-cloud/`](evidence/2026-12-24-gemma4-e4b-cloud/).
