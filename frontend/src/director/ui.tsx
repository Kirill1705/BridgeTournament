import { createContext, useContext, useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { AlertCircle, Check, LoaderCircle, Search, X } from 'lucide-react'
import { Link } from 'react-router-dom'
import { Api, ApiError, pairName, states, type Desk, type Pair, type Stage } from './model'
import { useDirectorUpdates } from './useDirectorUpdates'

type Prompt = { title: string, content: ReactNode, accept: string, danger?: boolean }
type Action = () => Promise<string | void>
type Controls = {
  dialogs: ReactNode,
  api: Api, version: number, busy: boolean, refresh: () => void,
  show: (title: string, content: ReactNode) => void, close: () => void,
  ask: (prompt: Prompt) => Promise<void>, run: (action: Action, change?: boolean) => void
}
const UI = createContext<Controls | null>(null)
export const Workspace = createContext<Desk | null>(null)
export const useUI = () => useContext(UI)!
export const useDesk = () => useContext(Workspace)!
const cancelled = Symbol()
const message = (error: unknown) => error instanceof ApiError ? error.message :
  error instanceof TypeError ? 'Ошибка соединения. Обновите данные перед повтором.' :
    error instanceof Error ? error.message : 'Не удалось выполнить действие.'

function Dialog({ title, children, close }: { title: string, children: ReactNode, close: () => void }) {
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const node = ref.current!
    node.showModal()
    return () => node.close()
  }, [])
  return <dialog ref={ref} aria-label={title} onCancel={e => { e.preventDefault(); close() }}>
    <div className="bar dialog-head"><h2>{title}</h2><button className="icon" aria-label="Закрыть" onClick={close}><X/></button></div>
    <div className="dialog-content">{children}</div>
  </dialog>
}

export function ControlsProvider({ api, children }: { api: Api, children: ReactNode }) {
  const [modal, setModal] = useState<{title: string, content: ReactNode}>()
  const [prompt, setPrompt] = useState<Prompt & { answer: (yes: boolean) => void }>()
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')
  const locked = useRef(false)
  const { version, refresh, disconnected } = useDirectorUpdates(api.id, !!modal || !!prompt || busy)
  const close = () => { if (!locked.current) { setModal(undefined); setError('') } }
  const show = (title: string, content: ReactNode) => { setError(''); setModal({ title, content }) }
  const ask = (p: Prompt) => new Promise<void>((resolve, reject) => {
    setPrompt({ ...p, answer: yes => { setPrompt(undefined); if (yes) resolve(); else reject(cancelled) } })
  })

  async function run(action: Action, change = true) {
    if (locked.current) return
    locked.current = true
    setBusy(true)
    setError('')
    setNotice('')
    try {
      const result = await action()
      if (change) { setModal(undefined); refresh() }
      if (result) setNotice(result)
    } catch (e) {
      if (e !== cancelled) setError(message(e))
    } finally { locked.current = false; setBusy(false) }
  }

  useEffect(() => {
    if (!notice) return
    const handle = window.setTimeout(() => setNotice(''), 4300)
    return () => window.clearTimeout(handle)
  }, [notice])
  const problem = error && <div role="alert" className="problem"><AlertCircle/>{error}
    <button aria-label="Закрыть сообщение" onClick={() => setError('')}><X/></button></div>
  const dialogs = <>
    {modal && <Dialog title={modal.title} close={close}>{modal.content}{problem}</Dialog>}
    {prompt && <Dialog title={prompt.title} close={() => prompt.answer(false)}>
      {prompt.content}
      <div className="actions end"><button className="btn" onClick={() => prompt.answer(false)}>Отмена</button>
        <button className={'btn ' + (prompt.danger ? 'danger' : 'solid')} onClick={() => prompt.answer(true)}>{prompt.accept}</button></div>
    </Dialog>}
    {notice && <div className="toast" role="status"><Check/>{notice}</div>}
  </>
  return <UI.Provider value={{ api, version, busy, show, close, refresh, ask, run, dialogs }}>
    {disconnected && <p className="warning" role="status">Восстанавливаем соединение. Данные могут устареть.</p>}
    {!modal && problem}
    {children}
  </UI.Provider>
}

export function useRemote<T>(path?: string) {
  const { api, version, refresh } = useUI()
  const [result, set] = useState<{ path: string, version: number, data?: T, error?: string, denied?: boolean }>()
  useEffect(() => {
    if (!path) return
    const controller = new AbortController()
    api.request<T>(path, 'GET', undefined, controller.signal).then(data => {
      if (!controller.signal.aborted) set({ path, version, data })
    }).catch(error => {
      if (!controller.signal.aborted) set({ path, version, error: message(error), denied: error.status === 403 })
    })
    return () => controller.abort()
  }, [api, version, path])
  const loaded = result?.path === path && (result?.version === version || result?.data !== undefined)
  const placeholder = !path ? null : !loaded ? <div className="muted actions"><LoaderCircle className="spinning"/>Загрузка…</div>
    : result?.error ? <div className="problem" role="alert">{result.error}
      {result.denied && api.id ? <Link to="/director">К турнирам</Link> :
        <button onClick={result.denied ? () => window.location.reload() : refresh} type="button">Повторить</button>}</div> : null
  return { data: loaded ? result?.data : undefined, placeholder }
}

export function Form({ children, submit, label, disabled, change }: {
  children: ReactNode, submit: (values: FormData) => Promise<string | void>, label: string, disabled?: boolean, change?: boolean
}) {
  const { run, busy } = useUI()
  function send(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const values = new FormData(e.currentTarget)
    run(() => submit(values), change)
  }
  return <form onSubmit={send}>{children}
    <button type="submit" className="btn solid" disabled={busy || disabled}>{busy && <LoaderCircle className="spinning"/>}{label}</button>
  </form>
}

export function SearchBox({ value, set, label }: { value: string, set: (s: string) => void, label: string }) {
  return <div className="searchbox"><Search/><input type="search" aria-label={label} placeholder={label}
    value={value} onChange={e => set(e.target.value)}/></div>
}

export function Status({ stage }: { stage: Stage }) {
  return <span className={'status ' + stage}>{states[stage]}</span>
}
export function Empty({ children }: { children: ReactNode }) {
  return <div className="empty">{children}</div>
}
export function PairSelect({ pairs, label, name, value, set, except, optional }: {
  pairs: Pair[], label: string, name: string, value?: string, set?: (id: string) => void, except?: string, optional?: boolean
}) {
  return <label>{label}<select name={name} required={!optional} value={value} onChange={e => set?.(e.target.value)}>
    <option value="">{optional ? 'Все пары' : 'Выберите пару'}</option>
    {pairs.filter(p => p.id !== except).map(p => <option key={p.id} value={p.id}>{pairName(p)}</option>)}
  </select></label>
}
export function Numeric({ name, label, value, optional }: { name: string, label: string, value?: number, optional?: boolean }) {
  return <label>{label}<input type="number" name={name} min="1" defaultValue={value} required={!optional}
    placeholder={optional ? 'Автоматически' : undefined}/></label>
}
type RecordLayout = 'schedule' | 'match' | 'drafts'

export function Table({ heads, children, layout, scrollLabel }: {
  heads: ReactNode[], children: ReactNode, layout?: 'protocol' | RecordLayout, scrollLabel?: string
}) {
  const classes = layout ? 'table-box records ' + layout : 'table-box'
  return <div className={scrollLabel ? classes + ' scroll-table' : classes}
    role={scrollLabel ? 'region' : undefined} aria-label={scrollLabel} tabIndex={scrollLabel ? 0 : undefined}><table>
    <thead><tr>{heads.map((h, i) => <th key={i}>{h}</th>)}</tr></thead><tbody>{children}</tbody>
  </table></div>
}

export function RecordTable({ heads, rows, layout }: {
  heads: string[], rows: { key: string | number, cells: ReactNode[] }[], layout: RecordLayout
}) {
  return <Table heads={heads} layout={layout}>{rows.map(({ key, cells }) =>
    <tr key={key}>{cells.map((value, i) => <td key={i} data-label={heads[i] || undefined}>{value}</td>)}</tr>
  )}</Table>
}
