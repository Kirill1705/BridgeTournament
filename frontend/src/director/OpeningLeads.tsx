import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from 'react'
import { ChartNoAxesColumn, LoaderCircle, X } from 'lucide-react'
import { deskPath, type Entry, type Protocol } from './model'
import { Contract } from './Suits'
import { useUI } from './ui'

type Analysis = { leader: string, declarer: string, contract: string, results: Record<string, number> }
type Selection = { id: string, revision: number, deal: string, analysis?: Analysis, error?: string }
type Leads = { selected?: Selection, toggle: (entry?: Entry) => void }
const LeadContext = createContext<Leads | null>(null)

export function BoardLayout({ protocol, children }: { protocol: Protocol, children: ReactNode }) {
  const { api } = useUI()
  const { board, entries } = protocol
  const hands = board.deal?.hands
  const deal = hands && [board.id, hands.N, hands.E, hands.S, hands.W].join(' ')
  const [selection, set] = useState<Selection>()
  const request = useRef<AbortController | null>(null)
  const selected = selection && selection.deal === deal && entries.some(({ entry }) =>
    entry.id === selection.id && entry.revision === selection.revision) ? selection : undefined

  useEffect(() => () => request.current?.abort(), [api, deal])
  useEffect(() => {
    if (selection && !selected) {
      request.current?.abort()
      set(undefined)
    }
  }, [selection, selected])

  function toggle(entry?: Entry) {
    request.current?.abort()
    if (!entry || !deal || (entry.id === selected?.id && !selected.error)) {
      set(undefined)
      return
    }
    const controller = new AbortController()
    request.current = controller
    const { id, revision } = entry
    set({ id, revision, deal })
    api.request<Analysis>(deskPath + '/boards/' + board.number + '/entries/' + id + '/opening-leads',
      'POST', { revision, hands }, controller.signal).then(analysis => {
      if (!controller.signal.aborted) set({ id, revision, deal, analysis })
    }).catch(error => {
      if (!controller.signal.aborted) set({ id, revision, deal,
        error: error instanceof TypeError ? 'Не удалось связаться с сервером.' : error.message })
    })
  }

  return <LeadContext.Provider value={hands && Object.keys(hands).length === 4 ? { selected, toggle } : null}>
    <div className="board-layout">{children}</div>
  </LeadContext.Provider>
}

export function LeadButton({ entry }: { entry: Entry }) {
  const leads = useContext(LeadContext)
  if (!leads || !entry.declarer || entry.contract.toLowerCase() === 'pass') return null
  const active = leads.selected?.id === entry.id && !leads.selected.error
  const pending = active && !leads.selected?.analysis
  const label = pending ? 'Отменить расчёт атак' : active ? 'Скрыть атаки' : 'Показать атаки'
  return <button className="lead-toggle" title={label} aria-label={label} aria-pressed={active}
    onClick={() => leads.toggle(entry)}>
    {pending ? <LoaderCircle className="spinning"/> : <ChartNoAxesColumn/>}
    {pending ? 'Расчёт' : 'Атаки'}
  </button>
}

export function LeadNotice() {
  const leads = useContext(LeadContext)
  const title = useRef<HTMLDivElement>(null)
  const analysis = leads?.selected?.analysis
  const error = leads?.selected?.error
  useEffect(() => {
    if (analysis || error) title.current?.scrollIntoView({ block: 'nearest' })
  }, [analysis, error])
  if (!leads?.selected) return null
  const close = <button className="icon" aria-label="Закрыть анализ атак" onClick={() => leads.toggle()}><X/></button>
  if (error) return <div className="problem" ref={title} role="alert">{error}{close}</div>
  return <div className="lead-notice" ref={title} role="status">
    {analysis ? <div>Атаки {analysis.leader} против <Contract value={analysis.contract}/> {analysis.declarer}
      <small>Результат разыгрывающего</small></div> : 'Считаем атаки…'}
    {close}
  </div>
}

export function useLeadScores(direction: string) {
  const analysis = useContext(LeadContext)?.selected?.analysis
  return analysis?.leader === direction ? analysis.results : undefined
}
