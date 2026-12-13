/**
 * These integration tests drive a running bot over HTTP at BOT_URL. That bot needs a
 * live, paired Foundry relay, which cannot be stood up in CI. They are therefore
 * opt-in: set RUN_LIVE_TESTS=1 (after pairing the bot — see TESTING.md) to run them.
 * Without it, the suites are skipped so `pnpm test` stays green while still
 * type-checking every file through ts-jest.
 */
export const liveDescribe = process.env.RUN_LIVE_TESTS ? describe : describe.skip;
