import Layout from '../components/Layout'

// TODO: Run tools/gen_ciphers.py with BLOCK_IDS_CONCATENATED filled in.
// Replace with its "CHALLENGE 10 LAYER B" output.
const LAYER_B_CIPHERTEXT = 'TODO_RUN_GEN_CIPHERS_PY'

// TODO: Replace with actual unlisted YouTube embed URL for the oscilloscope video
// Format: https://www.youtube.com/embed/VIDEO_ID
const YOUTUBE_EMBED_C10 = 'TODO_YOUTUBE_EMBED_C10'

export default function Archivist() {
  return (
    <Layout>
      <div style={{ marginBottom: '88px' }}>
        <p>Day 117.</p>
        <br />
        <p>I understand it now.</p>
        <br />
        <p>
          The Archivist doesn't keep you. It just makes sure you can't leave
          without leaving something behind.
        </p>
        <br />
        <p>I left everything I had.</p>
        <br />
        <p>All that's left is a way to reach me.</p>
        <br />
        <p>If you're reading this, you found it.</p>
        <br />
        <p>Don't wait too long to call.</p>
      </div>

      <img
        src="/bbb/images/archive_final.png"
        alt=""
        style={{ marginBottom: '88px', width: '100%' }}
      />

      <p style={{
        fontSize: '13px',
        lineHeight: '1.8',
        color: '#404040',
        wordBreak: 'break-all',
        letterSpacing: '0.05em',
        maxWidth: '100%',
        fontFamily: 'Share Tech Mono, Courier New, monospace',
        marginBottom: '88px',
      }}>
        {LAYER_B_CIPHERTEXT}
      </p>

      <div style={{
        position: 'relative',
        paddingBottom: '56.25%',
        height: 0,
        overflow: 'hidden',
        background: '#000',
        marginBottom: '88px',
      }}>
        <iframe
          src={YOUTUBE_EMBED_C10}
          style={{
            position: 'absolute',
            top: 0,
            left: 0,
            width: '100%',
            height: '100%',
            border: 'none',
          }}
          allow="autoplay; encrypted-media"
          allowFullScreen
        />
      </div>

      <p style={{ color: '#1c1c1c', fontSize: '12px' }}>
        find the light that shouldn't exist underground.
      </p>
    </Layout>
  )
}
