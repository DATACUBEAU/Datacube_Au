/** Launch contract, deliberately separate from historic subscription rights.
 * New sales require a separately reviewed release; no env/client override.
 * This is public display policy, not evidence of a paid entitlement.
 */
export const AU_LAUNCH_POLICY = {
  version: 'local-first-v1',
  checkoutEnabled: false,
  adsEnabled: false,
  rewardsEnabled: false,
  cloudEnabled: false,
  freeCore: ['text_chat', 'document_reading', 'document_search', 'smart_notes', 'practice'],
  pro: {
    availability: 'coming_soon',
    currency: 'NGN',
    weeklyKobo: 150000,
    monthlyKobo: 450000,
    adFreePlanned: true,
    premiumToolsConfirmed: false,
  },
} as const;

export function newCheckoutAvailability(): { enabled: false; code: string; message: string } {
  return { enabled: false, code: 'local_pro_not_launched', message: 'New AU Pro purchases are not available yet. Existing subscriptions can still be managed.' };
}
