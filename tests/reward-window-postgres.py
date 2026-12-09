"""Exercise the V2 review candidate on a temporary, Unix-socket-only PostgreSQL cluster."""
import concurrent.futures
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import uuid


CANDIDATE = Path(__file__).resolve().parents[1] / "docs/architecture/reward-window-v2-candidate.sql"
SCHEMA = "reward_v2_candidate"


class RewardWindowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        bindir = os.getenv("PG_BINDIR") or subprocess.check_output(["pg_config", "--bindir"], text=True).strip()
        cls.binaries = Path(bindir)
        cls.root = Path(cls.enterClassContext(tempfile.TemporaryDirectory(prefix="au-reward-v2-")))
        cls.compiled = cls.root / "compiled"
        repo = CANDIDATE.parents[2]
        rewards = repo / "src/lib/server/rewards"
        subprocess.run(["node", repo / "node_modules/typescript/bin/tsc",
                        "--skipLibCheck", "--module", "commonjs", "--target", "es2020",
                        "--moduleResolution", "node", "--types", "node", "--outDir", cls.compiled,
                        rewards / "admob-verifier.ts", rewards / "reward-engine.ts",
                        rewards / "postgres-reward-store.ts"], cwd=repo, check=True)
        (cls.compiled / "package.json").write_text('{"type":"commonjs"}')
        cls.data = cls.root / "data"
        subprocess.run([cls.binaries / "initdb", "-D", cls.data, "-U", "postgres", "-A", "trust", "--no-locale"],
                       stdout=subprocess.DEVNULL, check=True)
        cls.start()
        cls.addClassCleanup(cls.stop)
        cls.psql = [cls.binaries / "psql", "-h", cls.root, "-p", "5432", "-U", "postgres", "-d", "postgres",
                    "-XAtq", "-v", "ON_ERROR_STOP=1", "-f", "-"]
        cls.sql("create role anon; create role authenticated; create role service_role bypassrls;"
                "create schema auth; create table auth.users(id uuid primary key);")
        cls.sql(CANDIDATE.read_text())
        cls.sql(CANDIDATE.with_name("reward-window-offline-v2-candidate.sql").read_text())
        print(cls.sql("select version()"), flush=True)

    @classmethod
    def start(cls):
        subprocess.run([cls.binaries / "pg_ctl", "-D", cls.data, "-l", cls.root / "server.log",
                        "-o", f"-c listen_addresses= -c unix_socket_directories={cls.root} -c port=5432",
                        "-w", "start"], stdout=subprocess.DEVNULL, check=True)

    @classmethod
    def stop(cls):
        subprocess.run([cls.binaries / "pg_ctl", "-D", cls.data, "-m", "fast", "-w", "stop"],
                       stdout=subprocess.DEVNULL, check=True)

    @classmethod
    def sql(cls, query):
        result = subprocess.run(cls.psql, input=query, capture_output=True, text=True, timeout=30)
        if result.returncode:
            raise RuntimeError(result.stderr)
        return result.stdout.strip()

    def setUp(self):
        self.account = str(uuid.uuid4())
        self.sql(f"insert into auth.users values ('{self.account}')")

    def intent(self, feature="image", account=None):
        token = uuid.uuid4().hex
        self.sql(f"set role service_role; insert into {SCHEMA}.intents(id,account_id,feature,provider,expires_at)"
                 f" values ('{token}','{account or self.account}','{feature}','admob',now()+interval '1 hour')")
        return token

    def call(self, expression):
        return self.sql(f"set role service_role; select {SCHEMA}.{expression}")

    def grant(self, intent, tx):
        return self.call(f"grant_verified('{intent}','admob','{tx}')")

    def reserve(self, op, feature="image"):
        return self.call(f"reserve('{self.account}','{feature}','{op}')")

    def finish(self, op, success, feature="image"):
        return self.call(f"finish('{self.account}','{feature}','{op}',{str(success).lower()})")

    def balance(self, feature="image", account=None):
        return int(self.call(f"balance('{account or self.account}','{feature}')"))

    def claim(self, intent, device, feature="image", account=None):
        raw = self.call(f"claim_lease('{account or self.account}','{device}','{feature}','{intent}')")
        return json.loads(raw) if raw else None

    def test_offline_device_claim_is_unique_and_recoverable(self):
        original = self.intent()
        self.assertEqual(self.grant(original, original), "granted")
        device_a, device_b = uuid.uuid4().hex, uuid.uuid4().hex
        self.assertIsNone(self.claim(original, device_a, account=str(uuid.uuid4())))
        self.assertIsNone(self.claim(original, device_a, feature="voice"))
        self.assertIsNone(self.claim(uuid.uuid4().hex, device_a))
        with self.assertRaisesRegex(RuntimeError, "permission denied"):
            self.sql(f"set role authenticated; select {SCHEMA}.claim_lease("
                     f"'{self.account}','{device_a}','image','{original}')")

        with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
            leases = list(pool.map(lambda device: self.claim(original, device), [device_a, device_b] * 4))
        successful = [lease for lease in leases if lease]
        self.assertEqual(len(successful), 4)
        self.assertEqual(successful, [successful[0]] * 4)
        lease = successful[0]
        issued_ms = int(self.sql(f"select (extract(epoch from issued_at)*1000)::bigint "
                                 f"from {SCHEMA}.windows where intent_id='{original}'"))
        self.assertIn(lease["deviceId"], [device_a, device_b])
        self.assertGreater(lease["sequence"], 0)
        self.assertEqual(lease, {"id": original, "accountId": self.account, "feature": "image",
                                "deviceId": lease["deviceId"], "sequence": lease["sequence"], "units": 5,
                                "issuedAt": issued_ms, "expiresAt": issued_ms + 7_200_000})
        self.assertEqual(self.balance(), 0)
        self.assertEqual(self.reserve(uuid.uuid4().hex), "rejected")
        self.stop()
        self.start()
        self.assertEqual(self.claim(original, lease["deviceId"]), lease)

    def test_offline_and_online_share_one_budget_and_deadline(self):
        original = self.intent()
        self.assertEqual(self.grant(original, original), "granted")
        device = uuid.uuid4().hex
        late_op = uuid.uuid4().hex
        self.assertEqual(self.reserve(late_op), "reserved")
        with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:
            pending = [pool.submit(self.reserve, uuid.uuid4().hex) for _ in range(3)]
            handoff = pool.submit(self.claim, original, device)
            accepted = sum(job.result() == "reserved" for job in pending)
            lease = handoff.result()
        self.assertEqual(lease["units"] + accepted + 1, 5)
        self.assertEqual(self.balance(), 0)
        self.assertEqual(self.claim(original, device), lease)

        self.sql(f"update {SCHEMA}.windows set issued_at = clock_timestamp() - interval '2 hours' "
                 f"where intent_id='{original}'")
        self.assertIsNone(self.claim(original, device))
        replacement = self.intent()
        self.assertEqual(self.grant(replacement, replacement), "granted")
        self.assertIsNone(self.claim(original, device))
        self.assertEqual(self.finish(late_op, False), "released")
        self.assertEqual(self.balance(), 5)
        next_lease = self.claim(replacement, device)
        self.assertGreater(next_lease["sequence"], lease["sequence"])
        self.assertEqual(next_lease["units"], 5)
        self.assertEqual(self.finish(late_op, False), "released")
        self.assertEqual(self.balance(), 0)

    def test_signed_callback_through_postgres_store(self):
        script = Path(__file__).with_name("reward-window-signed-callback.mjs")
        intent = self.intent()
        self.sql(f"update {SCHEMA}.intents set expires_at = date_trunc('seconds', expires_at) "
                 f"+ interval '123456 microseconds' where id = '{intent}'")
        subprocess.run(["node", script, self.compiled, self.binaries / "psql",
                        self.root, intent], check=True, timeout=30)
        self.assertEqual(self.balance(), 5)
        self.assertEqual(self.call(f"balance('{self.account}','voice')"), "0")

    def test_role_and_account_isolation(self):
        for role in ("anon", "authenticated"):
            with self.assertRaisesRegex(RuntimeError, "permission denied"):
                self.sql(f"set role {role}; select * from {SCHEMA}.windows")
            with self.assertRaisesRegex(RuntimeError, "permission denied"):
                self.sql(f"set role {role}; select {SCHEMA}.balance('{self.account}','image')")
        isolated = str(uuid.uuid4())
        self.sql(f"insert into auth.users values ('{isolated}')")
        for feature in ("image", "voice", "podcast"):
            self.assertEqual(self.grant(self.intent(feature), uuid.uuid4().hex), "granted")
            self.assertEqual(self.balance(feature), 5)
            self.assertEqual(self.balance(feature, isolated), 0)
        self.assertEqual(self.reserve(uuid.uuid4().hex, "voice"), "reserved")
        self.assertEqual([self.balance(f) for f in ("image", "voice", "podcast")], [5, 4, 5])

    def test_parallel_grants_reservations_and_replay(self):
        # Each call opens its own transaction and independent psql connection.
        intents = [self.intent() for _ in range(8)]
        with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
            grants = list(pool.map(lambda intent: self.grant(intent, intent), intents))
            self.assertCountEqual(grants, ["granted"] + ["rejected"] * 7)
            op = uuid.uuid4().hex
            duplicate = list(pool.map(self.reserve, [op] * 8))
            self.assertCountEqual(duplicate, ["reserved"] + ["already_reserved"] * 7)
            self.assertEqual(self.balance(), 4)
            settles = list(pool.map(lambda _: self.finish(op, False), range(8)))
            self.assertEqual(settles, ["released"] * 8)
            self.assertEqual(self.balance(), 5)
            distinct = list(pool.map(self.reserve, [uuid.uuid4().hex for _ in range(8)]))
            self.assertCountEqual(distinct, ["reserved"] * 5 + ["rejected"] * 3)
        self.assertEqual(self.grant(self.intent(), uuid.uuid4().hex), "rejected")
        self.assertEqual(self.balance(), 0)
        self.assertEqual(self.grant(self.intent("podcast"), intents[0]), "duplicate")
        self.assertEqual(self.balance("podcast"), 0)
        self.assertEqual(self.grant(intents[grants.index("granted")], uuid.uuid4().hex), "duplicate")

    def test_expiry_late_success_and_failure_and_restart(self):
        first, blocked = self.intent(), self.intent()
        self.assertEqual(self.grant(first, first), "granted")
        self.assertEqual(self.grant(blocked, blocked), "rejected")
        cancel, success = uuid.uuid4().hex, uuid.uuid4().hex
        self.assertEqual(self.reserve(cancel), "reserved")
        self.assertEqual(self.reserve(success), "reserved")
        self.stop()
        self.start()
        self.assertEqual(self.balance(), 3)
        # Set the timestamp in the disposable fixture. Check the precise boundary
        # within one outer statement, whose statement_timestamp stays fixed.
        balance = f"{SCHEMA}.balance('{self.account}','image')"
        self.sql(f"""do $$ begin
            update {SCHEMA}.windows set issued_at = statement_timestamp() - interval '2 hours' + interval '1 microsecond'
            where account_id='{self.account}';
            if {balance} <> 3 then raise exception 'expired early'; end if;
            update {SCHEMA}.windows set issued_at = statement_timestamp() - interval '2 hours'
            where account_id='{self.account}';
            if {balance} <> 0 then raise exception 'failed to expire'; end if;
        end $$;""")
        self.assertEqual(self.grant(blocked, blocked), "duplicate")
        self.assertEqual(self.reserve(uuid.uuid4().hex), "rejected")
        new = self.intent()
        self.assertEqual(self.grant(new, new), "granted")
        self.assertEqual(self.finish(cancel, False), "released")
        self.assertEqual(self.finish(success, True), "committed")
        self.assertEqual(self.finish(success, False), "committed")
        self.assertEqual(self.reserve(success), "committed")
        self.assertEqual(self.balance(), 5)


if __name__ == "__main__":
    unittest.main(verbosity=2)
