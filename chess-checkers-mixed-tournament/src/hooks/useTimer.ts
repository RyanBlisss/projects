import { useState, useRef, useCallback, useEffect } from 'react'

export function useTimer() {
  const [elapsed, setElapsed] = useState(0)
  const [running, setRunning] = useState(false)
  const t0Ref = useRef<number>(0)
  const ivRef = useRef<ReturnType<typeof setInterval> | null>(null)

  const start = useCallback(() => {
    if (running) return
    t0Ref.current = Date.now() - elapsed * 1000
    ivRef.current = setInterval(() => {
      setElapsed(Math.floor((Date.now() - t0Ref.current) / 1000))
    }, 500)
    setRunning(true)
  }, [running, elapsed])

  const stop = useCallback(() => {
    if (!running) return
    if (ivRef.current) clearInterval(ivRef.current)
    setRunning(false)
  }, [running])

  const reset = useCallback(() => {
    if (ivRef.current) clearInterval(ivRef.current)
    setRunning(false)
    setElapsed(0)
  }, [])

  const setTo = useCallback((secs: number) => {
    if (ivRef.current) clearInterval(ivRef.current)
    setRunning(false)
    setElapsed(secs)
  }, [])

  // Cleanup on unmount
  useEffect(() => () => { if (ivRef.current) clearInterval(ivRef.current) }, [])

  const display = `${Math.floor(elapsed / 60)}:${String(elapsed % 60).padStart(2, '0')}`

  return { elapsed, running, display, start, stop, reset, setTo }
}
