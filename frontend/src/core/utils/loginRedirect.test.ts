import { beforeEach, describe, expect, it, vi } from 'vitest';
import { loginPathFrom, storeReturnPath, takeReturnPath, toReturnPath } from '@app/utils/loginRedirect';

vi.mock('@app/constants/app', () => ({
  BASE_PATH: '/pdf',
  withBasePath: (path: string) => `/pdf${path}`,
}));

describe('loginRedirect', () => {
  beforeEach(() => window.sessionStorage.clear());

  it.each([
    ['/sign', '/sign'],
    ['/sign?page=2#top', '/sign?page=2#top'],
    ['/pdf/sign?page=2', '/sign?page=2'],
    ['/pdf', '/'],
    ['/pdf-tools', '/pdf-tools'],
  ])('keeps the app page %s', (candidate, expected) => {
    expect(toReturnPath(candidate)).toBe(expected);
  });

  it.each([
    null,
    '',
    'sign',
    'https://evil.example/sign',
    '//evil.example/sign',
    '/\\evil.example/sign',
    '/pdf//evil.example',
    '/login?from=%2Fsign',
    '/pdf/login',
    '/auth/callback',
  ])('goes home instead of %s', (candidate) => {
    expect(toReturnPath(candidate)).toBe('/');
  });

  it('adds the page to the login address, except for the home page', () => {
    expect(loginPathFrom('/pdf/sign?page=2', { expired: 'true' })).toBe('/login?expired=true&from=%2Fsign%3Fpage%3D2');
    expect(loginPathFrom('/pdf/')).toBe('/login');
  });

  it('gives a stored page back once', () => {
    storeReturnPath('/sign');
    expect(takeReturnPath()).toBe('/sign');
    expect(takeReturnPath()).toBe('/');
  });
});
