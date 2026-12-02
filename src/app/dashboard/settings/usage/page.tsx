import { Clock } from 'lucide-react';

export default function UsagePage() {
  return (
    <main className="mx-auto w-full max-w-5xl space-y-5 px-4 py-6 sm:px-6 sm:py-8">
      <header>
        <h1 className="text-2xl font-bold tracking-tight sm:text-3xl">Usage</h1>
        <p className="mt-1 text-sm text-muted-foreground">Credits and reward activity.</p>
      </header>
      <section aria-labelledby="usage-coming-soon" className="rounded-2xl border bg-card px-5 py-12 text-center sm:py-16">
        <div className="mx-auto mb-4 flex h-12 w-12 items-center justify-center rounded-full bg-muted text-muted-foreground">
          <Clock className="h-6 w-6" aria-hidden="true" />
        </div>
        <h2 id="usage-coming-soon" className="text-lg font-semibold">Coming soon</h2>
        <p className="mx-auto mt-2 max-w-sm text-sm text-muted-foreground">Credit balance and activity history will appear here when the feature launches. No credits or ad rewards are available yet.</p>
      </section>
    </main>
  );
}
