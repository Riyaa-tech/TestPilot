export interface SystemInfo {
  name: string
  version: string
  schemaVersion: string | null
  mlService: { status: string; version?: string; model_version?: string | null }
}

export async function fetchSystemInfo(): Promise<SystemInfo> {
  const response = await fetch('/api/v1/system/info')
  if (!response.ok) {
    throw new Error(`Backend returned ${response.status}`)
  }
  return response.json()
}
