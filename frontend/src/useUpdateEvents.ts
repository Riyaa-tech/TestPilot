import { useEffect, useRef } from 'react'

export interface UpdateEvent {
  type: 'update'
  projectId: number
  updateId: number
  mode: string
}

/**
 * Listens on the backend's WebSocket for newly analysed updates and calls onEvent for those of
 * one project. Reconnects after a short pause if the connection drops.
 */
export function useUpdateEvents(projectId: number, onEvent: (e: UpdateEvent) => void) {
  const handler = useRef(onEvent)
  handler.current = onEvent

  useEffect(() => {
    let socket: WebSocket | null = null
    let retry: ReturnType<typeof setTimeout> | undefined
    let stopped = false
    const connect = () => {
      const scheme = window.location.protocol === 'https:' ? 'wss' : 'ws'
      socket = new WebSocket(`${scheme}://${window.location.host}/ws/updates`)
      socket.onmessage = (message) => {
        try {
          const event = JSON.parse(message.data) as UpdateEvent
          if (event.type === 'update' && event.projectId === projectId) handler.current(event)
        } catch {
          /* ignore malformed messages */
        }
      }
      socket.onclose = () => {
        if (!stopped) retry = setTimeout(connect, 5000)
      }
    }
    connect()
    return () => {
      stopped = true
      clearTimeout(retry)
      socket?.close()
    }
  }, [projectId])
}
