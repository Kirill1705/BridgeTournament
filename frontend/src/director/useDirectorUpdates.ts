import { useEffect, useEffectEvent, useRef, useState } from 'react'

/** Re-read the visible REST resources after commits, never replace an open editor. */
export function useDirectorUpdates(id: string, paused: boolean) {
  const [version, setVersion] = useState(0)
  const [disconnected, setDisconnected] = useState(false)
  const pending = useRef(false)

  function refresh() {
    pending.current = false
    setVersion(n => n + 1)
  }
  const flush = useEffectEvent(() => {
    if (pending.current && !paused && !document.hidden) refresh()
  })
  useEffect(() => { if (!paused) flush() }, [paused])

  useEffect(() => {
    const url = new URL('/api/director/live' + (id ? '/' + encodeURIComponent(id) : ''), location.href)
    url.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:'
    let socket: WebSocket | undefined
    let retry: number | undefined
    let batch: number | undefined
    let watchdog: number | undefined
    let attempts = 0
    let stopped = false

    function invalidate() {
      pending.current = true
      if (batch !== undefined) return
      batch = window.setTimeout(() => {
        batch = undefined
        flush()
      }, 200)
    }

    function connect() {
      if (stopped || socket || !navigator.onLine) return
      window.clearTimeout(retry)
      const current = new WebSocket(url)
      socket = current
      function expectHeartbeat() {
        window.clearTimeout(watchdog)
        watchdog = window.setTimeout(() => current.close(), 65000)
      }
      expectHeartbeat()
      current.onmessage = event => {
        if (stopped || socket !== current) return
        expectHeartbeat()
        if (event.data === 'ready') {
          attempts = 0
          setDisconnected(false)
          // Also cover commits between the initial GET and the subscription.
          invalidate()
        } else if (event.data === 'changed') invalidate()
      }
      current.onclose = event => {
        if (stopped || socket !== current) return
        socket = undefined
        window.clearTimeout(watchdog)
        if (event.code === 1008) {
          stopped = true
          refresh()
          return
        }
        setDisconnected(true)
        const delay = Math.min(30000, 1000 * 2 ** attempts++)
        retry = window.setTimeout(connect, delay + Math.random() * 500)
      }
    }
    function resume() {
      if (document.hidden || stopped) return
      connect()
      invalidate()
    }
    connect()
    window.addEventListener('online', resume)
    window.addEventListener('focus', resume)
    document.addEventListener('visibilitychange', resume)
    return () => {
      stopped = true
      window.removeEventListener('online', resume)
      window.removeEventListener('focus', resume)
      document.removeEventListener('visibilitychange', resume)
      window.clearTimeout(batch)
      window.clearTimeout(retry)
      window.clearTimeout(watchdog)
      socket?.close()
    }
  }, [id])

  return { version, refresh, disconnected }
}
