import Layout from '../components/Layout'

// TODO: Run tools/gen_ciphers.py and replace with its "CHALLENGE 8" output
const AES_CIPHERTEXT = 'TODO_RUN_GEN_CIPHERS_PY'

export default function Frequency() {
  return (
    <Layout>
      <div style={{ marginBottom: '64px' }}>
        <p>Day 89.</p>
        <br />
        <p>I understand now what it collects.</p>
        <br />
        <p>Not people. Not souls. Attention.</p>
        <br />
        <p>
          Every mind that finds it feeds it. You are feeding it now.
          I was feeding it for 89 days.
        </p>
        <br />
        <p>I'm not afraid anymore.</p>
        <br />
        <p>I'm just very, very tired.</p>
      </div>

      <p style={{
        fontSize: '13px',
        lineHeight: '1.8',
        color: '#525252',
        wordBreak: 'break-all',
        letterSpacing: '0.05em',
        maxWidth: '100%',
        fontFamily: 'Share Tech Mono, Courier New, monospace',
      }}>
        {AES_CIPHERTEXT}
      </p>
    </Layout>
  )
}
