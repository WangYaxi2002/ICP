# Word games

The room sends an action type and payload and returns a player-specific game view. IDs are platform account IDs. Render names from the room roster. Every round exposes `round`, `phase`, and `allowed` (the actions available to the viewer). The room envelope contains the current deadline. Only use the game view to render submissions. The host may send `FINISH_GAME {}` in either game. Reports for a completed match contain only public entries.

## MIND_SYNC · 心意相通

2–6 seated players. Every round starts in `WORD_ENTRY`. Players submit one word, then everyone sees the words in seat order. At least two identical submissions and no differing submissions immediately finish the game. Different submissions move play to `WORD_REVEAL`; strictly more than half of online seated players can agree on a match. The next round preserves the previous words for association. One answer per player per round. The view contains:

- `players: string[]`, `submitted: string[]`, `myWord: string|null`, `entries: [{playerId,word}]` (empty before reveal), `previous: [{playerId,word}]`
- `votes: string[]`, `onlinePlayers: string[]`, `votesNeeded: number`, `finalWord: string|null`, `result: null|"EXACT"|"VOTED"|"ENDED"`
- Actions: `SUBMIT_WORD {word}`, `AGREE {}` (one vote per online player), `NEXT_ROUND {}` in reveal. The final word for a voted match is the first revealed word in seat order; all submitted variants are retained in the report. No individual scores.

## WORD_CHAIN · 首尾造句

Exactly two seated clue writers. The two writers automatically participate in sentence writing. Other members, including spectators and the referee, may enroll before reveal. Each clue is one Unicode letter. Submit a sentence whose first and last letters are the clues, in either order. Opening/closing punctuation is ignored when validating boundaries. Sentences may contain up to 500 Unicode code points. Invalid boundaries return `SENTENCE_ENDPOINTS`. The original sentence text is kept after trimming and Unicode NFC normalization.

- `CLUE_ENTRY`: `SUBMIT_CHAR {character}`, `JOIN_WRITING {}`. Both characters stay secret until both arrive.
- `WRITING`: `JOIN_WRITING {}`, `SUBMIT_SENTENCE {sentence}`, `REVEAL {}`. 180 seconds from revealing the two clues. Reveal after all enrolled participants submit, or after any submission if the room host, a clue writer, or the referee requests it. If the deadline passes with no submissions, the first subsequent submission reveals immediately.
- `SENTENCE_REVEAL`: `LIKE {authorId}`, `SPOTLIGHT {authorId}`, `NEXT_ROUND {}`. Room members may like each other’s entries once. Only the referee can choose the spotlight, and may choose a different entry during the same reveal. Both actions forbid voting for oneself.
- The view contains `writers: string[]`, `participants: string[]`, `clueSubmitted: string[]`, `sentenceSubmitted: string[]`, `myCharacter: string|null`, `mySentence: string|null`, `clues: [{playerId,character}]`, `entries: [{authorId,sentence,likes,likedByMe,spotlight}]`, `scores: { [accountId]: number }`, `spotlight: string|null`. Clues and sentences are empty arrays while concealed.
- A submitted sentence earns 1, each like earns its author 1, and the current spotlight earns its author 3. These totals carry forward when the host, referee, or either clue writer starts the next round. The room can end the game without a target score or round limit.
