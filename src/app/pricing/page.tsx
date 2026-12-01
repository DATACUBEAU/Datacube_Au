import Link from 'next/link';
import { AU_LAUNCH_POLICY } from '@/lib/billing/local-launch-policy';
import { Button } from '@/components/ui/button';
import { CompanyFooter } from '@/components/company-footer';

export default function PricingPage() {
  return (
    <div className="flex min-h-dvh flex-col">
      <main className="mx-auto w-full max-w-4xl flex-1 px-6 py-16">
        <Link href="/" className="text-sm font-medium text-primary">DataCube AU</Link>
        <h1 className="mt-3 text-3xl font-bold">Study freely. Choose ad-free when available.</h1>
        <p className="mt-4 text-muted-foreground">AU is local-first. Download compatible models and study on your Android device without relying on cloud AI.</p>
        <div className="mt-8 grid gap-4 sm:grid-cols-2">
          <section className="rounded-2xl border bg-card p-6">
            <h2 className="text-xl font-semibold">AU Free</h2>
            <p className="mt-2 text-3xl font-bold">Free</p>
            <p className="mt-3 text-sm text-muted-foreground">Local chat, document search, notes and practice. Advertising may support the free experience when approved and appropriate.</p>
            <Button asChild className="mt-6"><Link href="/download">Download for Android</Link></Button>
          </section>
          <section className="rounded-2xl border bg-card p-6">
            <h2 className="text-xl font-semibold">AU Pro</h2>
            <p className="mt-2 text-lg font-semibold">Coming soon</p>
            <p className="mt-2 text-sm text-muted-foreground">Proposed launch prices: ₦{(AU_LAUNCH_POLICY.pro.weeklyKobo / 100).toLocaleString('en-NG')} weekly or ₦{(AU_LAUNCH_POLICY.pro.monthlyKobo / 100).toLocaleString('en-NG')} monthly. Final prices will be confirmed before checkout opens.</p>
            <p className="mt-3 text-sm text-muted-foreground">Planned ad-free experience and access to selected local tools without a paid usage allowance. Exact tools, pricing and availability will be confirmed before launch.</p>
            <p className="mt-6 text-sm text-muted-foreground">New purchases are not available for this offering yet.</p>
          </section>
        </div>
        <p className="mt-6 text-sm text-muted-foreground">Local features depend on your device, storage and installed models. Account services and downloads need internet access. Cloud AI and credits are not available for this launch.</p>
        <p className="mt-4 text-sm text-muted-foreground">Existing subscription terms and account management remain available.</p>
        <Button asChild variant="outline" className="mt-4"><Link href="/login?redirectTo=%2Fdashboard%2Fsettings%2Fsubscription">Manage existing subscription</Link></Button>
      </main>
      <CompanyFooter/>
    </div>
  );
}
