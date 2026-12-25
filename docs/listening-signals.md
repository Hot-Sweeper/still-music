# What a listen can tell us

A listener tries a song for twelve seconds, adds it to a playlist and skips ahead. The next morning they choose it again. The save and return are useful evidence. Counting that first skip against the song would teach Still to avoid a successful discovery.

## What the evidence supports

* **Intent changes the meaning of a skip.** [Spotify’s discovery studies](https://research.atspotify.com/2018/07/understanding-and-evaluating-user-satisfaction-with-music-discovery) combined interviews, logs, experiments and a satisfaction survey. Some listeners skimmed to save music for later. Saves and subsequent listening helped distinguish successful sessions. Comparing behavior with each listener’s own baseline improved the metrics.
* **Order matters.** A [randomized playlist sequencing experiment](https://research.atspotify.com/2023/10/exploiting-sequential-music-preferences-via-optimisation-based-sequencing) reduced skips by 2.73% relative to its baseline. A track can work in a different sequence. [Research on negative feedback](https://arxiv.org/abs/2406.04488) also found different benefits from explicit dislikes and skips in an internet radio model. A deliberate “Less like this” deserves its own signal.
* **Replay has a history.** [Hanna](https://arxiv.org/abs/1711.05237) evaluated duration and repeated plays as implicit feedback. [Reiter-Haas and colleagues](https://arxiv.org/abs/2108.02138) found that recency and frequency helped predict repeat listening, with further gains from familiarity and songs heard together. These studies predict behavior. They cannot establish that a song played on repeat is wearing out its welcome.
* **Who picked the song matters.** [Spotify’s diversity analysis](https://research.atspotify.com/2020/12/algorithmic-effects-on-the-diversity-of-consumption-on-spotify) observed different listening patterns across user and system selections. Separate a direct song choice, starting a playlist, and the next autoplay track. Otherwise the system can reinforce its own previous choices.

## Hypotheses to test in Still

1. Give a deliberate choice more weight once the listener stays. A tap followed by a playback error, a seek, or an interruption gives little evidence. Count seconds actually played. Ignore unplayed suggestions.
2. Keep playlist saves positive through a quick skip. Let an eventual deliberate replay strengthen the signal. Measure time to save from the first real listen. A quick save could reflect familiarity, a slow one could follow several rewarding listens. Compare those patterns within the same listener before trusting any speed bonus.
3. Treat moving a song up as a small hint about what fits next. Count a burst of drag corrections once. Estimate playlist use from recent listening across distinct days so one long autoplay session cannot dominate. Test whether either hint predicts a voluntary return beyond what saves already tell us.
4. Give heavily repeated tracks a temporary rest in automatic suggestions. Preserve their influence on similar songs. Let a fresh manual choice override the rest. Revisit an older favourite occasionally and observe the response.

## How to check

Replay history in time order using only events available before each prediction. Compare likes, plays and skips alone with one additional signal at a time. Track voluntary returns within a day and a week, saves followed by a later listen, repeated quick skips and artist variety. Separate direct selections from autoplay. Leave recent examples pending until their observation window closes. [Delayed reward research](https://research.atspotify.com/2023/07/optimizing-for-the-long-term-without-delay) illustrates this issue in podcasts. The music windows here are test choices.

A historical comparison can check predictions for music the listener encountered. It cannot tell us how an unheard alternative would have landed. Keep any exploratory picks infrequent, within plausible matches, and evaluate them separately. Keep observations on the device. No study above establishes universal weights for queue edits, playlist use or save speed.
