'use client';

import { useEffect, useState } from 'react';
import { ImageIcon, Mic, Radio, RefreshCw } from 'lucide-react';
import { useSupabaseUser } from '@/hooks/use-supabase-auth';

const features = [
  { id: 'image', title: 'Photos & camera', Icon: ImageIcon },
  { id: 'voice', title: 'Voice notes', Icon: Mic },
  { id: 'podcast', title: 'Podcast generation', Icon: Radio },
] as const;

type Balance = { feature: string; remaining: number; limit: number; expiresAt: string | null };
type Summary = { state: 'summary'; serverNow?: number; balances: Balance[] } |
  { state: 'exempt' | 'unavailable' | 'error' | 'loading' };

export default function UsagePage() {
  const [user, session, loading] = useSupabaseUser();
  return (
    <main className="mx-auto w-full max-w-5xl space-y-6 px-4 py-6 sm:px-6 sm:py-8">
      <h1 className="text-2xl font-bold tracking-tight sm:text-3xl">Usage</h1>
      {loading ? <p role="status">Checking account…</p> :
        user && session?.user.id === user.id && session.access_token ?
          <RewardBalances key={user.id} token={session.access_token} /> :
          <p>Sign in to view your usage.</p>}
    </main>
  );
}

function RewardBalances({ token }: { token: string }) {
  const [data, setData] = useState<Summary>({ state: 'loading' });
  const [now, setNow] = useState(0);
  const [refresh, setRefresh] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    let active = true;
    const timeout = setTimeout(() => controller.abort(), 15000);
    setData({ state: 'loading' });
    async function load() {
      try {
        const result = await fetch('/api/rewards', {
          method: 'POST', cache: 'no-store', signal: controller.signal,
          headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/x-www-form-urlencoded' },
          body: 'action=summary',
        });
        if (!result.ok) throw new Error();
        const next: Summary = await result.json();
        if (next.state !== 'exempt' && next.state !== 'unavailable' &&
            (next.state !== 'summary' || !features.every(({ id }) =>
              next.balances.some(row => row.feature === id)))) throw new Error();
        if (active) {
          if (next.state === 'summary') setNow(next.serverNow ?? Date.now());
          setData(next);
        }
      } catch {
        if (active) setData({ state: 'error' });
      } finally { clearTimeout(timeout); }
    }
    void load();
    return () => { active = false; controller.abort(); clearTimeout(timeout); };
  }, [token, refresh]);

  useEffect(() => {
    if (data.state !== 'summary') return;
    const offset = (data.serverNow ?? Date.now()) - Date.now();
    const last = Math.max(0, ...data.balances.map(row => Date.parse(row.expiresAt ?? '') || 0));
    let timer: ReturnType<typeof setTimeout> | undefined;
    function tick() {
      const current = Date.now() + offset;
      setNow(current);
      if (last > current) timer = setTimeout(tick, Math.min(1000, last - current));
    }
    tick();
    return () => clearTimeout(timer);
  }, [data]);

  return (
    <section aria-labelledby="reward-title" className="space-y-4">
      <div className="flex items-center justify-between gap-3">
        <h2 id="reward-title" className="text-lg font-semibold">Android rewards</h2>
        <button type="button" onClick={() => setRefresh(n => n + 1)} disabled={data.state === 'loading'}
          className="inline-flex items-center gap-2 rounded-full border px-4 py-2 text-sm disabled:opacity-50">
          <RefreshCw aria-hidden="true" className="h-4 w-4" /> Refresh
        </button>
      </div>
      <div role="status" className="text-sm text-muted-foreground">
        {data.state === 'loading' && 'Checking balances…'}
        {data.state === 'error' && 'Couldn’t load balances. Try again.'}
        {data.state === 'exempt' && 'Included in your plan.'}
        {data.state === 'unavailable' && 'Balances unavailable.'}
        {data.state === 'summary' && 'Each feature has its own timer.'}
      </div>
      {data.state === 'summary' && <>
        <div className="grid gap-4 md:grid-cols-3">
          {features.map(({ id, title, Icon }) => {
            const row = data.balances.find(item => item.feature === id)!;
            const ms = (Date.parse(row.expiresAt ?? '') || 0) - now;
            const seconds = Math.max(0, Math.ceil(ms / 1000));
            const left = seconds ? row.remaining : 0;
            const time = new Date(seconds * 1000).toISOString().slice(seconds >= 3600 ? 11 : 14, 19);
            return (
              <article key={id} className={'space-y-4 rounded-2xl border p-5 ' +
                (left ? 'bg-card' : 'bg-muted/40 text-muted-foreground')}>
                <h3 className="flex items-center gap-2 font-medium"><Icon className={left ? 'h-5 w-5 text-primary' : 'h-5 w-5'} aria-hidden="true" />{title}</h3>
                <p><strong className="text-3xl tabular-nums">{left}</strong> of {row.limit} uses left</p>
                <div aria-hidden="true" className="flex gap-1">
                  {Array.from({ length: row.limit }, (_, i) => <span key={i}
                    className={'h-1.5 flex-1 rounded-full ' + (i < left ? 'bg-primary' : 'bg-muted')} />)}
                </div>
                <p role="timer" className="text-sm tabular-nums text-muted-foreground">
                  {!seconds ? 'Inactive' : left ? time + ' left' : 'Empty · ' + time + ' left'}
                </p>
              </article>
            );
          })}
        </div>
        <p className="max-w-2xl text-sm leading-relaxed text-muted-foreground">
          On supported Android editions, one ad unlocks 5 uses for 2 hours. Refill at zero. The timer stays the same.
        </p>
      </>}
    </section>
  );
}
