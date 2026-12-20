'use client';

import Link from 'next/link';
import { Button } from '@/components/ui/button';
import { Icons } from '@/components/icons';
import { CompanyFooter } from '@/components/company-footer';
import { Home, Menu } from 'lucide-react';
import { getRetentionPolicyNotice } from '@/lib/plans/subscription-policy';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';

export default function PolicyPage() {
  const retentionPolicy = getRetentionPolicyNotice();
  const navLinks = [
    { href: '/', label: 'Home', icon: Home },
    { href: '/features', label: 'Features' },
    { href: '/about', label: 'About' },
    { href: '/policy', label: 'Policy' },
  ];

  return (
    <div className="w-full min-h-dvh bg-transparent text-foreground">
      <header className="sticky top-0 z-50 w-full border-b border-border/40 bg-background/95 backdrop-blur-sm">
        <div className="mx-auto flex w-full max-w-7xl items-center justify-between px-4 py-4 sm:px-6 lg:px-8">
          <Link href="/" className="flex items-center space-x-2">
            <Icons.logo className="h-7 w-7 text-primary" />
            <span className="font-headline text-lg font-bold">DataCube AU</span>
          </Link>
          <nav className="hidden items-center space-x-8 md:flex">
            <Link href="/" className="text-sm font-medium text-muted-foreground transition-colors hover:text-primary flex items-center gap-1">
              <Home className="h-4 w-4" /> Home
            </Link>
            <Link href="/features" className="text-sm font-medium text-muted-foreground transition-colors hover:text-primary">Features</Link>
            <Link href="/about" className="text-sm font-medium text-muted-foreground transition-colors hover:text-primary">About</Link>
            <Link href="/policy" className="text-sm font-medium text-primary transition-colors">Policy</Link>
          </nav>
          <div className="flex items-center justify-end gap-2 sm:gap-4">
            <Button asChild className="hidden md:flex">
              <Link href="/download">Download for Android</Link>
            </Button>
            <div className="md:hidden">
              <DropdownMenu>
                <DropdownMenuTrigger asChild>
                  <Button variant="outline" size="icon">
                    <Menu className="h-5 w-5" />
                    <span className="sr-only">Open menu</span>
                  </Button>
                </DropdownMenuTrigger>
                <DropdownMenuContent align="end">
                  {navLinks.map((link) => (
                    <DropdownMenuItem key={link.href} asChild>
                      <Link href={link.href} className="flex items-center gap-2">
                        {link.icon && <link.icon className="h-4 w-4" />}
                        {link.label}
                      </Link>
                    </DropdownMenuItem>
                  ))}
                  <DropdownMenuItem asChild>
                    <Link href="/download" className="flex items-center gap-2 font-semibold">
                      Download for Android
                    </Link>
                  </DropdownMenuItem>
                </DropdownMenuContent>
              </DropdownMenu>
            </div>
          </div>
        </div>
      </header>

      <main className="mx-auto max-w-5xl px-4 py-12 sm:px-6 lg:px-8">
       

        <section id="terms" className="space-y-4">
          <h1 className="font-headline text-3xl font-bold">Terms of Service</h1>
          <p className="text-muted-foreground">
            These Terms govern your use of the DataCube AU application. By using the service, you acknowledge and accept these terms.
          </p>
          <p className="text-muted-foreground">
            This service is operated by Zahed Investment Ltd.
          </p>
          <h2 className="font-headline text-xl font-semibold">User Responsibilities</h2>
          <ul className="list-disc space-y-2 pl-6 text-muted-foreground">
            <li>Provide accurate information and keep your account secure.</li>
            <li>Use the service only for lawful, educational, and personal study purposes.</li>
            <li>Respect intellectual property rights; upload only materials you have the right to use.</li>
            <li>Do not attempt to disrupt, reverse‑engineer, or bypass security or access controls.</li>
            <li>Avoid harmful content, spam, automated scraping, or abusive usage patterns.</li>
            <li>Report issues that impact security, privacy, or service integrity.</li>
          </ul>
          <h2 className="font-headline text-xl font-semibold">Acceptable Use</h2>
          <ul className="list-disc space-y-2 pl-6 text-muted-foreground">
            <li>No copyright infringement, malware distribution, or unlawful content.</li>
            <li>No attempts to overload the system or degrade service for others.</li>
            <li>No commercial resale or white‑labeling without prior written permission.</li>
          </ul>
          <h2 className="font-headline text-xl font-semibold">Content and Availability</h2>
          <ul className="list-disc space-y-2 pl-6 text-muted-foreground">
            <li>You retain rights to your documents. AU may extract text and create derived notes, indexes, answers and practice questions to provide study features.</li>
            <li>AU-generated content can be inaccurate or incomplete. Review answers and source passages; revision forecasts do not guarantee exam outcomes.</li>
            <li>Service availability may vary; features can change or be suspended for maintenance or safety.</li>
          </ul>
        </section>

        <section id="privacy" className="mt-12 space-y-4">
          <h1 className="font-headline text-3xl font-bold">Privacy Policy</h1>
          <p className="text-muted-foreground">
            This policy describes how we handle your data when you use DataCube AU.
          </p>
          <p className="text-muted-foreground">
            Datacube AU is owned and operated by Zahed Investment Ltd.
          </p>
          <h2 className="font-headline text-xl font-semibold">Optional Android advertising</h2>
          <p className="text-muted-foreground">
            Free-plan users aged 18 or older can opt in to native ads on Home, Documents and Settings.
            The website and Uptodown edition uses Start.io. The OPPO edition uses Google AdMob.
            You can decline and continue studying or withdraw permission under Settings.
          </p>
          <p className="text-muted-foreground">
            These providers may process your IP address, device identifiers, device details and ad interactions
            to deliver and measure ads and prevent fraud. AU does not supply your documents, messages,
            recordings or study notes as ad targeting data. For provider controls and retention details,
            see the <a href="https://www.start.io/policy/privacy-policy/" className="underline">Start.io privacy policy</a> and
            the <a href="https://policies.google.com/technologies/partner-sites" className="underline">Google partner policy</a>.
          </p>
          <h2 className="font-headline text-xl font-semibold">Data We Process</h2>
          <ul className="list-disc space-y-2 pl-6 text-muted-foreground">
            <li>Account details (for authenticated users) such as email and profile metadata.</li>
            <li>Documents, extracted text, search indexes, generated answers and study outputs used by the Android workspace. Local study processing is designed to run on your device with installed models. Any cloud features you use may process the information necessary to provide them.</li>
            <li>Subscription and payment-related account information needed to manage access and billing.</li>
            <li>Voice notes you choose to record, and generated audio used by narration and study conversations.</li>
            <li>Usage metadata and event logs for reliability. Android users may optionally share their phone model, Android version and AU app version for compatibility support; they can remove that report in Settings. This report does not include a permanent hardware identifier or location.</li>
            <li>App storage, preferences, and website cookies or local storage used for account sessions and site functionality.</li>
          </ul>
          <h2 className="font-headline text-xl font-semibold">Security</h2>
          <ul className="list-disc space-y-2 pl-6 text-muted-foreground">
            <li>We use security measures designed to protect account data and service communications. Protect access to your device and any external backup folders you select.</li>
            <li>Access is restricted and monitored; we minimize collection to what is necessary.</li>
          </ul>
          <h2 className="font-headline text-xl font-semibold">Retention and Deletion</h2>
          <ul className="list-disc space-y-2 pl-6 text-muted-foreground">
            <li>For cloud-stored documents, signed-out uploads are deleted after {retentionPolicy.signedOutDays} days. Free and Promo documents expire after {retentionPolicy.freeDays} days, while paid Pro documents expire after {retentionPolicy.paidProDays} days.</li>
            <li>Local files and generated content are managed on your device, separately from cloud retention periods. Deleting the app may remove app-private data. Model ZIP backups saved to a folder you select can remain after uninstalling; manage those copies yourself.</li>
            <li>You may request deletion of eligible account data sooner via account settings.</li>
          </ul>
          <h2 className="font-headline text-xl font-semibold">Your Rights</h2>
          <ul className="list-disc space-y-2 pl-6 text-muted-foreground">
            <li>Access, export, and delete your data where available.</li>
            <li>Withdraw consent and stop using the service at any time.</li>
          </ul>
          <h2 className="font-headline text-xl font-semibold">Updates</h2>
          <p className="text-muted-foreground">We may update these terms and policies. Material changes will be communicated within the app. Continued use constitutes acceptance of the updated terms.</p>
        </section>

        <section className="mt-12">
          <div className="rounded-lg border border-primary/20 bg-card p-6">
            <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
              <p className="text-sm text-muted-foreground">Need more info?</p>
              <div className="flex gap-2">
                <Button asChild variant="outline" size="sm">
                  <Link href="/download">Get Android app</Link>
                </Button>
                <Button asChild size="sm">
                  <Link href="/features">Explore Features</Link>
                </Button>
              </div>
            </div>
          </div>
        </section>
      </main>

      <CompanyFooter />
    </div>
  );
}

