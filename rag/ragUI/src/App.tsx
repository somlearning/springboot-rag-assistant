import { useEffect, useRef, useState } from 'react'
import ReactMarkdown from 'react-markdown'
import remarkGfm from 'remark-gfm'
import { ask, type AskResponse } from './api'
import { linkCitations } from './citations'

const EXAMPLES = [
  'How do I configure a custom DataSource?',
  'How do I change the port the embedded server listens on?',
  'How do I enable Actuator endpoints over HTTP?',
  'How do I bake sourdough bread?',
]

export default function App() {
  const [question, setQuestion] = useState('')
  const [result, setResult] = useState<AskResponse | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)
  const [elapsed, setElapsed] = useState(0)
  const abortRef = useRef<AbortController | null>(null)

  // Elapsed-time counter while waiting: answers take a few seconds, and a moving number reassures
  useEffect(() => {
    if (!loading) return
    const started = Date.now()
    setElapsed(0)
    const timer = setInterval(() => setElapsed((Date.now() - started) / 1000), 100)
    return () => clearInterval(timer)
  }, [loading])

  async function submit(text: string) {
    const q = text.trim()
    if (!q || loading) return
    abortRef.current?.abort()
    const controller = new AbortController()
    abortRef.current = controller

    setLoading(true)
    setError(null)
    setResult(null)
    try {
      setResult(await ask(q, controller.signal))
    } catch (e) {
      if (!(e instanceof DOMException && e.name === 'AbortError')) {
        setError(e instanceof Error ? e.message : String(e))
      }
    } finally {
      setLoading(false)
    }
  }

  function cancel() {
    abortRef.current?.abort()
    setLoading(false)
  }

  const cited = result?.sources.filter((s) => s.cited) ?? []
  const otherSources = result?.sources.filter((s) => !s.cited) ?? []

  return (
    <div className="page">
      <header>
        <h1>Spring Boot Docs Assistant</h1>
        <p className="subtitle">Answers grounded in the Spring Boot 4.1 reference documentation, with links to the exact sections.</p>
      </header>

      <form
        className="ask-form"
        onSubmit={(e) => {
          e.preventDefault()
          submit(question)
        }}
      >
        <textarea
          value={question}
          onChange={(e) => setQuestion(e.target.value)}
          onKeyDown={(e) => {
            // Enter sends, Shift+Enter adds a new line
            if (e.key === 'Enter' && !e.shiftKey) {
              e.preventDefault()
              submit(question)
            }
          }}
          placeholder="Ask a question about Spring Boot…"
          rows={3}
          maxLength={1000}
          autoFocus
        />
        <div className="form-row">
          <div className="examples">
            {EXAMPLES.map((example) => (
              <button
                type="button"
                key={example}
                className="chip"
                disabled={loading}
                onClick={() => {
                  setQuestion(example)
                  submit(example)
                }}
              >
                {example}
              </button>
            ))}
          </div>
          {loading ? (
            <button type="button" className="secondary" onClick={cancel}>
              Cancel
            </button>
          ) : (
            <button type="submit" className="primary" disabled={!question.trim()}>
              Ask
            </button>
          )}
        </div>
      </form>

      {loading && (
        <div className="status" role="status">
          <span className="spinner" aria-hidden="true" /> Searching the docs and writing an answer… {elapsed.toFixed(1)} s
        </div>
      )}

      {error && (
        <div className="error" role="alert">
          <strong>Something went wrong.</strong> {error}
        </div>
      )}

      {result && (
        <main className="result">
          <section className="answer">
            <ReactMarkdown
              remarkPlugins={[remarkGfm]}
              components={{
                // Links (including citations) open the docs in a new tab
                a: ({ href, title, children }) => (
                  <a href={href} title={title} target="_blank" rel="noreferrer">
                    {children}
                  </a>
                ),
              }}
            >
              {linkCitations(result.answer, result.sources)}
            </ReactMarkdown>
          </section>

          <section className="sources">
            <h2>Sources</h2>
            {cited.length === 0 && <p className="muted">The answer didn't cite any of the retrieved sections.</p>}
            <ol>
              {[...cited, ...otherSources].map((s) => (
                <li key={s.number} className={s.cited ? 'cited' : 'not-cited'}>
                  <span className="source-number">[{s.number}]</span>
                  <a href={s.url} target="_blank" rel="noreferrer">
                    {s.breadcrumb}
                  </a>
                  <span className="score" title="Cosine similarity between the question and this section">
                    {s.score.toFixed(2)}
                  </span>
                  {!s.cited && <span className="tag">retrieved, not cited</span>}
                </li>
              ))}
            </ol>
          </section>

          <footer className="meta">
            {result.provider} · {result.model} · {(result.latencyMs / 1000).toFixed(1)} s · {result.inputTokens.toLocaleString()} in /{' '}
            {result.outputTokens.toLocaleString()} out tokens
          </footer>
        </main>
      )}
    </div>
  )
}
