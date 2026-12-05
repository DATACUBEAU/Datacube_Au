/** The historical database RPC returns a scalar boolean, never a truthy object.
 * Missing, malformed or failed responses cannot authorize destructive work. */
export class RetentionLeaseUnavailableError extends Error {
  constructor() {
    super('Retention execution requires the distributed database lease.');
    this.name = 'RetentionLeaseUnavailableError';
  }
}

export function requireRetentionLeaseDecision(data: unknown, error: unknown): boolean {
  if (error != null || typeof data !== 'boolean') {
    throw new RetentionLeaseUnavailableError();
  }
  return data;
}
