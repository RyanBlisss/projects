import Layout from '../components/Layout'

// TODO: Run tools/gen_ciphers.py with YOUTUBE_URL_C7 filled in.
// Replace with its "CHALLENGE 6" output.
const HEX_CONTENT = 'TODO_RUN_GEN_CIPHERS_PY'

export default function Challenge6() {
  return (
    <Layout>
      <div style={{ marginBottom: '72px' }}>
        <p>Day 67.</p>
        <br />
        <p>I stopped sleeping.</p>
        <br />
        <p>Not because I couldn't. Because sleep is when it comes closest.</p>
        <br />
        <p>
          I hear it in the space between frames. Between the seconds
          the camera doesn't record.
        </p>
        <br />
        <p>Between what you see and what sees you.</p>
      </div>

      <p style={{
        fontSize: '12px',
        lineHeight: '1.8',
        color: '#404040',
        wordBreak: 'break-all',
        letterSpacing: '0.1em',
        maxWidth: '100%',
        fontFamily: 'Share Tech Mono, Courier New, monospace',
      }}>
        {HEX_CONTENT}
      </p>
    </Layout>
  )
}
