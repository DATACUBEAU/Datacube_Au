import assert from 'node:assert/strict';
import { generateKeyPairSync, randomBytes, sign } from 'node:crypto';
import { spawn } from 'node:child_process';
import { createAdMobVerifier } from '../src/lib/server/rewards/admob-verifier.ts';
import { acceptReward } from '../src/lib/server/rewards/reward-engine.ts';
import { createPostgresRewardStore } from '../src/lib/server/rewards/postgres-reward-store.ts';

const [psql, socket, intent] = process.argv.slice(2);
// Exercise the production adapter's parameterized queries on the private fixture socket.
// psql quotes values as SQL literals. Every call uses a separate connection.
const query = (sql, params) => new Promise((resolve, reject) => {
  const args = ['-XAtq', '-h', socket, '-p', '5432', '-U', 'postgres', '-d', 'postgres',
    '-v', 'ON_ERROR_STOP=1', ...params.flatMap((v, i) => ['-v', 'arg' + (i + 1) + '=' + v]), '-f', '-'];
  const child = spawn(psql, args);
  let out = '', err = '';
  child.stdout.on('data', data => { out += data; });
  child.stderr.on('data', data => { err += data; });
  child.on('error', reject);
  child.on('close', status => {
    if (status !== 0) return reject(new Error(err));
    try { resolve({ rows: JSON.parse(out) }); } catch (error) { reject(error); }
  });
  const bound = sql.replace(/\$(\d+)/g, (_, i) => ":'arg" + i + "'");
  child.stdin.end("set role service_role; select coalesce(json_agg(r), '[]') from (" + bound + ') r;');
});
const store = createPostgresRewardStore(query);
const { publicKey, privateKey } = generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
const pem = publicKey.export({ format: 'pem', type: 'spki' });
const verifier = createAdMobVerifier(async id => id === '1' ? pem : null, new Set(['fixture-unit']));
const payload = 'ad_unit=fixture-unit&custom_data=' + intent + '&transaction_id=' +
  randomBytes(16).toString('hex') + '&timestamp=' + Date.now();
const signed = payload + '&signature=' + sign('sha256', Buffer.from(payload), privateKey).toString('base64url') + '&key_id=1';
const accept = raw => acceptReward('admob', raw, { admob: verifier }, store);
assert.equal(await accept(signed.replace('fixture-unit', 'unknown-unit')), 'rejected');
assert.equal(await accept(signed.replace('timestamp=', 'timestamp=1')), 'rejected');
assert.deepEqual((await Promise.all([accept(signed), accept(signed)])).sort(), ['duplicate', 'granted']);
assert.equal(await accept(signed), 'duplicate');
