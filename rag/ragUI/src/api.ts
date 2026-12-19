// Types mirror the Java records AskResponse / AskResponse.Source in the `generation` package.

export interface Source {
  number: number
  breadcrumb: string
  url: string
  score: number
  cited: boolean
}

export interface AskResponse {
  question: string
  answer: string
  sources: Source[]
  provider: string
  model: string
  inputTokens: number
  outputTokens: number
  latencyMs: number
}

/** An error from the API that keeps the HTTP status, so the UI can treat 429 differently. */
export class ApiError extends Error {
  status?: number
  constructor(message: string, status?: number) {
    super(message)
    this.name = 'ApiError'
    this.status = status
  }
}

/** POST /api/ask. Throws an Error with a readable message on failure. */
export async function ask(question: string, signal?: AbortSignal): Promise<AskResponse> {
  let response: Response
  try {
    response = await fetch('/api/ask', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ question }),
      signal,
    })
  } catch (e) {
    if (e instanceof DOMException && e.name === 'AbortError') throw e
    throw new Error('Could not reach the server. Is the Spring Boot app running on port 8080?')
  }

  if (!response.ok) {
    // Our controller returns {"error": "..."} for 400s; Spring's default error JSON has "message"/"error"
    let detail = ''
    try {
      const body = await response.json()
      detail = body.error ?? body.message ?? ''
    } catch {
      /* body wasn't JSON */
    }
    if (response.status === 502 || response.status === 504) {
      // The Vite dev proxy answers 502 when nothing is listening on :8080
      throw new Error('The Spring Boot API is not reachable. Is the app running on port 8080?')
    }
    if (response.status === 404) {
      throw new Error('404: /api/ask was not found. Is the latest version of the app running on port 8080?')
    }
    if (response.status === 429) {
      // Rate limit: 5 per minute per IP, 10 per day overall (see RateLimitConfig)
      const seconds = Number(response.headers.get('Retry-After'))
      const when = seconds > 0 ? `Try again in about ${Math.ceil(seconds)} s.` : 'Please try again later.'
      throw new ApiError(`${detail || 'Rate limit reached.'} ${when}`, 429)
    }
    throw new Error(`${response.status} ${response.statusText}${detail ? `: ${detail}` : ''}`)
  }
  return response.json()
}
