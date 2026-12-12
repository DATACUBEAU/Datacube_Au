/** Enforce the byte limit while reading the provider request body. */
export async function readBoundedWebhookBody(request: Request, maxBytes: number): Promise<string | null> {
  const length = request.headers.get('content-length');
  if (length && /^\d+$/.test(length) && Number(length) > maxBytes) {
    void request.body?.cancel().catch(() => undefined);
    return null;
  }
  if (!request.body) return '';
  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let size = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.byteLength;
      if (size > maxBytes) {
        void reader.cancel().catch(() => undefined);
        return null;
      }
      if (value.byteLength) chunks.push(value);
    }
    // Match Request.text() for a leading BOM, split UTF-8 and replacement characters.
    const text = new TextDecoder().decode(Buffer.concat(chunks, size));
    return Buffer.byteLength(text, 'utf8') <= maxBytes ? text : null;
  } finally {
    reader.releaseLock();
  }
}
