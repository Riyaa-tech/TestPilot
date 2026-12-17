import { SystemStatus } from './components/SystemStatus'

export default function App() {
  return (
    <div className="min-h-screen bg-slate-50">
      <header className="border-b border-slate-200 bg-white">
        <div className="mx-auto flex max-w-5xl items-center justify-between px-6 py-4">
          <h1 className="text-xl font-bold text-slate-900">TestPilot</h1>
          <span className="text-sm text-slate-500">Intelligent regression test selection</span>
        </div>
      </header>
      <main className="mx-auto max-w-5xl px-6 py-8">
        <SystemStatus />
      </main>
    </div>
  )
}
