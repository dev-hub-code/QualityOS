export interface FieldViolation {
  field: string;
  message: string;
}

export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly violations: FieldViolation[] = [],
  ) {
    super(message);
  }
}

export interface PageResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

let askForPassword: (() => Promise<boolean>) | null = null;

/** Set by the Control Center, the only place an action can need the password again. */
export function setReauthPrompt(prompt: (() => Promise<boolean>) | null) {
  askForPassword = prompt;
}

async function send<T>(url: string, init?: RequestInit): Promise<T> {
  const response = await fetch(url, {
    ...init,
    // The browser sets the multipart boundary itself.
    headers:
      typeof init?.body === "string"
        ? { "content-type": "application/json", ...(init.headers as Record<string, string> | undefined) }
        : undefined,
  });
  if (response.status === 204) {
    return undefined as T;
  }
  const payload = await response.json().catch(() => null);
  if (!response.ok) {
    if (response.status === 401 && url.startsWith("/api/v1") && typeof window !== "undefined") {
      hardNavigate("/login");
    }
    // The refused action changed nothing, so it is safe to send again.
    if (payload?.error?.code === "REAUTHENTICATION_REQUIRED" && askForPassword && (await askForPassword())) {
      return send<T>(url, init);
    }
    throw new ApiError(
      response.status,
      payload?.error?.code ?? "REQUEST_FAILED",
      payload?.error?.message ?? "Something went wrong. Please try again.",
      payload?.error?.violations,
    );
  }
  return payload?.data as T;
}

export const api = {
  get: <T>(path: string) => send<T>(`/api/v1${path}`),
  post: <T>(path: string, body?: unknown, headers?: Record<string, string>) =>
    send<T>(`/api/v1${path}`, { method: "POST", body: JSON.stringify(body ?? {}), headers }),
  put: <T>(path: string, body: unknown) =>
    send<T>(`/api/v1${path}`, { method: "PUT", body: JSON.stringify(body) }),
  delete: <T>(path: string) => send<T>(`/api/v1${path}`, { method: "DELETE" }),
  upload: <T>(path: string, form: FormData) => send<T>(`/api/v1${path}`, { method: "POST", body: form }),
};

/**
 * Saves a file the server makes, such as an export, under the name it gives. Sent with a body, it is a POST. Asks for
 * the password again when the action needs it, as other actions do.
 */
export async function downloadFile(path: string, body?: unknown, fallbackName = "download"): Promise<void> {
  const init: RequestInit =
    body === undefined
      ? {}
      : { method: "POST", body: JSON.stringify(body), headers: { "content-type": "application/json" } };
  const response = await fetch(`/api/v1${path}`, init);
  if (!response.ok) {
    const payload = await response.json().catch(() => null);
    if (payload?.error?.code === "REAUTHENTICATION_REQUIRED" && askForPassword && (await askForPassword())) {
      return downloadFile(path, body, fallbackName);
    }
    throw new ApiError(
      response.status,
      payload?.error?.code ?? "REQUEST_FAILED",
      payload?.error?.message ?? "The file could not be made. Please try again.",
      payload?.error?.violations,
    );
  }
  const name = /filename="?([^";]+)"?/.exec(response.headers.get("content-disposition") ?? "")?.[1];
  const url = URL.createObjectURL(await response.blob());
  const link = document.createElement("a");
  link.href = url;
  link.download = name ?? fallbackName;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

/** Session endpoints handled by the web server itself. */
/**
 * A session comes back as cookies, so all a page ever learns is whether email confirmation, or the
 * authenticator code, is still needed.
 */
export const session = {
  post: (path: string, body: unknown) =>
    send<{ verificationRequired?: boolean; secondFactorRequired?: boolean } | undefined>(`/api/auth/${path}`, {
      method: "POST",
      body: JSON.stringify(body),
    }),
};

/**
 * Full page load. Used when the session or organisation changes, because it also discards every cached
 * query, which client-side navigation would keep showing to the next user.
 */
export function hardNavigate(path: string) {
  window.location.assign(path);
}
