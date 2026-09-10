import Layout from '../components/Layout'

// TODO: Replace with actual unlisted YouTube embed URL
// Format: https://www.youtube.com/embed/VIDEO_ID
const YOUTUBE_EMBED = 'TODO_YOUTUBE_EMBED_C2'

export default function Anchor() {
  return (
    <Layout>
      <p style={{ color: '#333', fontSize: '13px', marginBottom: '36px' }}>
        He recorded everything.
      </p>

      <div style={{
        position: 'relative',
        paddingBottom: '56.25%',
        height: 0,
        overflow: 'hidden',
        background: '#000',
      }}>
        <iframe
          src={YOUTUBE_EMBED}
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

      <div style={{ marginTop: '56px' }}>
        <p>Day 23.</p>
        <br />
        <p>
          The signal has a rhythm. I've been transcribing it.
          It doesn't repeat. It's searching for something.
        </p>
        <br />
        <p>I've started to think it might be searching for me.</p>
        <br />
        <p>I left a copy of what I heard.</p>
      </div>
    </Layout>
  )
}
