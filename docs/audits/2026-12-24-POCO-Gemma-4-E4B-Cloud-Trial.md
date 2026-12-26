# POCO Local Intelligence: Gemma 4 E4B on a simulated phone (24 December 2026)

Research for phase 5, by Claude Code, 22:56 to 23:56 ICT (UTC+7). It ran in a cloud container on 4 CPU cores. Nothing was loaded onto the phone and nothing was put into the product.

**Result: E4B is better than Gemini Nano inside one app and no better across several.** It read Settings and used the calculator correctly in 6 of 6 runs. It finished none of the 6 runs that needed several apps. The smaller Gemma 4 E2B did worse: in 11 of its 18 runs it repeated one call until the run was stopped.

## Question

Nano has not finished a task across several apps with general tools ([summary](2026-12-22-POCO-Local-Intelligence-Summary.md#nano-as-an-agent-with-general-tools)). Does a larger model that would still fit on the phone do better on the same tasks?

## How it was tested

- **Models:** `gemma-4-E4B-it.litertlm` (3.49 GB, SHA-256 `5fe10535…5bd1d`) and `gemma-4-E2B-it.litertlm` (2.48 GB, `3bbd6af6…27415`) from the [LiteRT community](https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm), with LiteRT-LM 0.21.0 on the CPU, always taking the most likely word.
- **Tasks, tools and scoring:** those of 22 December, from their own files. One rule changed: `tap` prefers a key over a display that shows the same digit, as the short-step tools already did.
- **The phone:** a program that answers the tools with the screens recorded in December and a small Android-like shell. The parts that were cut from the records are filled in by hand. A scripted player solves every task on it, and wrong answers fail (13 of 13 tests).
- **Runs:** three of each task for each model. With this setting the runs of Settings, files and the web page repeat themselves almost word for word, so read those as one result, not three.

Nano ran on the real phone and on changing versions of the tools. Compare the two as a direction, not as rates.

## Results

| Task | E4B | E2B | Nano on the phone |
|---|---|---|---|
| Read facts in Settings | 3 of 3, 63–75 s | 3 of 3, 35–36 s | 6 of 6 |
| One sum in the calculator | 3 of 3, each read from the screen | 1 of 3 | 11 of 14, none shown to come from the screen |
| Sort five files and write an index | 0 of 3: every file and checksum right, lines in the wrong order | 0 of 3: repeated one listing | 0 of 4: files in the wrong folder |
| Read a web page into a file | 0 of 3: heading right, whole paragraph instead of its first sentence | 0 of 3: repeated one tap | 1 of 3 |
| Several apps, one long goal | 0 of 3 | 0 of 3 | 0 of 4 |
| Several apps, one short step at a time | 0 of 3 | 0 of 3 | 0 of 3 |

**Which part of a line is the value?** The question of 22 December, on six lines such as `16 BP2A.250605.031.A3`, asked in four ways:

| Way of asking | E4B | E2B |
|---|---|---|
| When the line is read | 8 of 12 | 4 of 12 |
| Later, with the next steps known | 9 of 12 | 8 of 12 |
| By filling in the next step | 10 of 16 | 5 of 16 |
| By the step that uses it | 12 of 16 | 8 of 16 |

For the Android version each model was right in 2 of 12 answers. Mostly it gave the build number or the whole line.

## Where E4B failed

- **Long goal across apps:** one run left a digit out of the sum and repeated it until the turns ran out. One typed the numbers instead of tapping them, which this calculator does not use, and then wrote a sum of its own (410 instead of 440). One tapped the digits of the build number until the turns ran out.
- **Short steps:** all three took `BP2A.250605.031.A3` as the Android version. Two went on to a wrong result, one kept tapping its digits. This is the same choice that Nano got wrong.
- **Files and web page:** the work was right and the form was not. Sorting lines and cutting out the first sentence are things a program does without a model.

## Speed and memory

| | Reads | Writes | Memory |
|---|---|---|---|
| E4B in the cloud, 4 cores | 55 tokens/s | 8.3 tokens/s | 3.0 GB for short questions, 3.5 GB in the first tasks, up to 5.5 GB over the batch |
| E2B in the cloud, 4 cores | 113 tokens/s | 17.7 tokens/s | 1.6 GB for short questions, up to 3.7 GB over the batch |
| E4B, published for a Galaxy S26 Ultra, CPU | 195 tokens/s | 17.7 tokens/s | 3.3 GB |
| E4B, published for a Galaxy S26 Ultra, GPU | 1,293 tokens/s | 22.1 tokens/s | 0.7 GB beside the GPU's |

The cloud figures are peaks of the process, which kept earlier conversations. POCO had 4.0 and 2.2 GB available at two readings that day with the Debian VM running, so Android might close POCO or the VM while E4B is loaded. Measured on 26 December, below.

## On POCO itself, 26 December

At the owner's word, E4B ran once on the phone, 07:17 to 07:21 ICT (UTC+7), in Google AI Edge Gallery 1.0.25 on its GPU. The app was on POCO's own display, with the Debian VM and AI Connector 5.5.2 running, on battery. The file is the app's own download (3,659,530,240 bytes), not the file used in the cloud.

| Measure | Result |
|---|---|
| Loading | 48.7 s, by the app |
| Reads | 2.8 and 27.9 tokens/s in two questions |
| First word | 18.9 and 2.4 s |
| Writes | 2.2 and 9.3 tokens/s |
| Memory | 5.2 GB, by the app. The phone's available memory fell from about 3.4 GB to 0.56 GB, and was 4.5 GB after the chat was left |
| Battery temperature | 37.8 °C before, 41.6 °C just after |

- **It fits, at the cost of everything else.** AI Connector and the VM stayed alive, and the VM answered throughout. Android closed the owner's background apps, among them a game and the browser, and closed and restarted Xiaomi services more than 200 times in four minutes. The load average reached 42.
- **Answers:** three questions in Vietnamese. A polite message of at most 30 words was good Vietnamese and three words over (33). A discount of 20% and then 10% on 500,000 began with 340,000, was then worked out correctly as 360,000, and ended by blaming the question for the difference. Asked for only the Android version in `16 BP2A.250605.031.A3`, it answered `Android 16 BP2A.250605.031.A3`, version and build number together. In the cloud it confused the same two.
- **Limits:** one run, three questions in one chat, the app's default sampling (temperature 1). Reading the screen during the answers added load, so an undisturbed run may be faster. AI Connector was not used as the model's tool.

## What it means

1. The larger model repairs the tapping, not the choice between two similar values. In short steps that choice stops E4B where it stopped Nano.
2. Three of the four kinds of failure are exact work: splitting a line, sorting, cutting a sentence. This supports lesson 6 of the summary, to let the program copy and handle values.
3. **Proposed next step, for the owner to decide:** give the tools these exact parts and repeat the six tasks in the cloud. Load E4B onto POCO only if it then finishes the tasks across several apps. Done on 25 December: [the result](2026-12-25-POCO-Gemma-4-E4B-Exact-Tools-Trial.md).

## Limits

- The phone is simulated. Its screens stand still, and apps that were not recorded only have a name.
- Three runs, no sampling, one wording of each task.
- Power on POCO is not measured. Speed, memory and temperature come from [one short run](#on-poco-itself-26-december).

## Evidence

[`evidence/2026-12-24-gemma4-e4b-cloud/`](evidence/2026-12-24-gemma4-e4b-cloud/): the simulated phone and its tests, the model process, the runner, and `runs.json` with all 36 runs and 112 answers. `setup.sh` prepares the machine, `test_sim.cjs` checks the phone without a model, `all.sh` repeats the batch. The Wi-Fi name in the simulated Settings was replaced after the runs.
