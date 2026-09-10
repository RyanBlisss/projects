export default function Layout({ children }) {
  return (
    <div style={{
      maxWidth: '780px',
      margin: '0 auto',
      padding: '88px 28px 140px',
    }}>
      {children}
    </div>
  )
}
