import { useEffect, useRef } from 'react'
import Layout from '../components/Layout'

// TODO: Run tools/gen_ciphers.py and replace with its "CHALLENGE 3" output
const CIPHERTEXT = 'TODO_RUN_GEN_CIPHERS_PY'

const HIDDEN_JOURNAL = `
  Day 31.

  It speaks in patterns I can almost understand.
  I encoded this before I understood what I was decoding.

  Do not trust what you can see.
`

export default function Marrow() {
  const ref = useRef(null)

  useEffect(() => {
    if (ref.current) {
      const comment = document.createComment(HIDDEN_JOURNAL)
      ref.current.prepend(comment)
    }
  }, [])

  return (
    <Layout>
      <div ref={ref}>
        <p style={{
          fontSize: '13px',
          lineHeight: '2',
          color: '#7a7a7a',
          wordBreak: 'break-all',
          letterSpacing: '0.12em',
          maxWidth: '100%',
        }}>
          {CIPHERTEXT}
        </p>
      </div>
    </Layout>
  )
}
