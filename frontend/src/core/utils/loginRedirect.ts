import { BASE_PATH, withBasePath } from '@app/constants/app';
import { isAuthRoute } from '@app/constants/routes';

const HOME_PATH = '/';
const STORAGE_KEY = 'stirling_login_return_path';

/**
 * The page to open after a login, as a path for the router (without the base path).
 * Anything that is not a page of this app, or is itself a login page, becomes the home page.
 */
export function toReturnPath(candidate: string | null | undefined): string {
  if (!candidate || !candidate.startsWith('/')) {
    return HOME_PATH;
  }

  let url: URL;
  try {
    url = new URL(candidate, window.location.origin);
  } catch {
    return HOME_PATH;
  }

  // "//host" and "/\host" are other sites, not paths
  if (url.origin !== window.location.origin || url.pathname.startsWith('//')) {
    return HOME_PATH;
  }

  const hasBasePath = BASE_PATH && (url.pathname === BASE_PATH || url.pathname.startsWith(`${BASE_PATH}/`));
  const pathname = (hasBasePath ? url.pathname.slice(BASE_PATH.length) : url.pathname) || HOME_PATH;

  if (pathname.startsWith('//') || isAuthRoute(pathname)) {
    return HOME_PATH;
  }

  return `${pathname}${url.search}${url.hash}`;
}

/** The login page's router path, remembering the page to come back to. */
export function loginPathFrom(currentPath: string, params: Record<string, string> = {}): string {
  const query = new URLSearchParams(params);
  const returnPath = toReturnPath(currentPath);
  if (returnPath !== HOME_PATH) {
    query.set('from', returnPath);
  }
  const search = query.toString();
  return search ? `/login?${search}` : '/login';
}

/** Leave the current page for the login page with a full page load. */
export function redirectToLogin(params: Record<string, string> = {}): void {
  const { pathname, search } = window.location;
  window.location.href = withBasePath(loginPathFrom(`${pathname}${search}`, params));
}

/** Keep the page to come back to while an identity provider handles the login. */
export function storeReturnPath(path: string): void {
  try {
    window.sessionStorage.setItem(STORAGE_KEY, path);
  } catch {
    // Storage can be unavailable; the login then ends on the home page
  }
}

/** Read and forget the page kept by storeReturnPath. */
export function takeReturnPath(): string {
  try {
    const path = window.sessionStorage.getItem(STORAGE_KEY);
    window.sessionStorage.removeItem(STORAGE_KEY);
    return toReturnPath(path);
  } catch {
    return HOME_PATH;
  }
}
