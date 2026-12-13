import dotenv from 'dotenv';
import path from 'path';

dotenv.config({ path: path.join(__dirname, '.env.test') });

const botUrl = process.env.BOT_URL || 'http://localhost:8090';

// Only health-check when the live suites are actually enabled (see helpers/live.ts).
beforeAll(async () => {
  if (!process.env.RUN_LIVE_TESTS) return;
  try {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 5000);
    const resp = await fetch(`${botUrl}/health`, { signal: controller.signal });
    clearTimeout(timeout);
    if (!resp.ok) throw new Error(`Health check returned ${resp.status}`);
  } catch (error) {
    const msg = error instanceof Error ? error.message : String(error);
    throw new Error(
      `\n\nCould not connect to the bot server at ${botUrl}\n` +
      `Error: ${msg}\n\n` +
      `Start the bot in test mode:\n` +
      `  BOT_TEST_MODE=true DISCORD_BOT_TOKEN=test mvn quarkus:dev -Pdev-endpoint\n`
    );
  }
}, 10000);
