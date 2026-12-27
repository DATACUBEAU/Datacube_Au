/** Launch contract, deliberately separate from historic subscription rights.
 * Website checkout remains subject to account and gateway checks.
 * This is public display policy, not evidence of a paid entitlement.
 */
export const AU_LAUNCH_POLICY = {
  version: 'local-first-v1',
  checkoutEnabled: true,
  adsEnabled: false,
  rewardsEnabled: false,
  cloudEnabled: false,
  freeCore: ['text_chat', 'document_reading', 'document_search', 'smart_notes', 'practice'],
  pro: {
    availability: 'available',
    currency: 'NGN',
    weeklyKobo: 150000,
    monthlyKobo: 450000,
    adFree: true,
    premiumToolsConfirmed: false,
  },
} as const;

export function newCheckoutAvailability(): { enabled: boolean; code: string; message: string } {
  return AU_LAUNCH_POLICY.checkoutEnabled
    ? { enabled: true, code: 'available', message: '' }
    : { enabled: false, code: 'checkout_paused', message: 'New purchases are paused.' };
}
