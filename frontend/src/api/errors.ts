import { isAxiosError } from 'axios';
import type { ProblemDetail } from './types';

export function getProblem(error: unknown): ProblemDetail | null {
  if (isAxiosError(error) && error.response?.data && typeof error.response.data === 'object') {
    return error.response.data as ProblemDetail;
  }
  return null;
}

export function getStatus(error: unknown): number | undefined {
  return isAxiosError(error) ? error.response?.status : undefined;
}

/** Human-readable message for an API error (RFC 7807 detail/title), or `fallback`. */
export function getErrorMessage(error: unknown, fallback: string): string {
  const problem = getProblem(error);
  if (problem?.detail) return problem.detail;
  if (problem?.title) return problem.title;
  if (isAxiosError(error) && !error.response) return fallback;
  if (error instanceof Error && error.message && !isAxiosError(error)) return error.message;
  return fallback;
}

/** Field errors from a 400 problem detail (`errors: {field: msg}`), for Mantine form `setErrors`. */
export function getFieldErrors(error: unknown): Record<string, string> {
  return getProblem(error)?.errors ?? {};
}
