import { useEffect, useState } from 'react'
import { ArrowLeft, ChevronLeft, ChevronRight, Copy, Download, Plus, Upload } from 'lucide-react'
import { Link, useSearchParams } from 'react-router-dom'
import { Skeleton } from '../Skeleton'
import { ApiError } from './model'
import { Empty, Form, Table, useRemote, useUI } from './ui'
import { useUpload } from './Upload'

export const templatePath = '/director/templates'
const teamType = 'team_round_robin'
const typeName = (type: string) => type === teamType ? 'Командное круговое' : 'Хауэлл'
type Template = {
  id: string, type: string, description?: string, authorLabel?: string, personal: boolean, pairsCount: number, roundsCount: number
}
type Meeting = { roundNumber: number, tableNumber: number, ns: number, ew: number, boardSetNumber: number }
type Draft = Record<string, string[]>
const columns = ['NS', 'EW', 'Набор']
const slot = (round: number, table: number) => round + ':' + table

function useSaveTemplate(path: string) {
  const { ask } = useUI()
  const { upload, indicator } = useUpload('Проверяем и сохраняем шаблон…')
  async function save(source: string | File) {
    const json = typeof source === 'string' ? source : source.text()
    const send = (confirmed: boolean) => upload(path, async () => ({ json: await json, confirmed }))
    try { await send(false) }
    catch (e) {
      if (!(e instanceof ApiError) || e.problem.code !== 'repeated-opponents') throw e
      await ask({ title: 'Добавить шаблон?', content: e.message, accept: 'Добавить' })
      await send(true)
    }
    return 'Шаблон сохранён в вашем профиле'
  }
  return { save, indicator }
}

export function TemplateUpload({ path, saved }: { path: string, saved?: () => void }) {
  const { busy } = useUI()
  const { save, indicator } = useSaveTemplate(path)
  return <Form label="Добавить шаблон" submit={async form => {
    const file = form.get('file') as File
    const result = await save(file)
    saved?.()
    return result
  }}>
    <label>Шаблон из файла JSON<input type="file" name="file" accept=".json,application/json" disabled={busy} required/></label>
    {indicator}
  </Form>
}

function TemplateEditor({ source, meetings = [], saved }: { source?: Template, meetings?: Meeting[], saved: () => void }) {
  const { save, indicator } = useSaveTemplate(templatePath)
  const [params] = useSearchParams()
  const [team, setTeam] = useState(source ? source.type === teamType : params.get('team') === 'true')
  const [pairCount, setPairs] = useState(String(source?.pairsCount ?? params.get('pairs') ?? ''))
  const [roundCount, setRounds] = useState(String(source?.roundsCount ?? params.get('rounds') ?? ''))
  const [round, setRound] = useState(1)
  const [visible, setVisible] = useState(10)
  const [draft, setDraft] = useState<Draft>(() => Object.fromEntries(meetings.map(m =>
    [slot(m.roundNumber, m.tableNumber), [String(m.ns), String(m.ew), String(m.boardSetNumber)]])))
  const pairs = Number(pairCount)
  const rounds = Number(roundCount)
  const tables = pairs / 2
  const ready = Number.isSafeInteger(tables) && pairs >= (team ? 4 : 2) && Number.isSafeInteger(rounds) && rounds > 0
  function edit(key: string, column: number, value: string) {
    const row = [...(draft[key] || ['', '', ''])]
    row[column] = value
    setDraft({ ...draft, [key]: row })
  }
  return <Form label="Сохранить в профиле" submit={async form => {
    const body: number[][] = []
    const usedRounds = new Set<number>()
    for (const [key, values] of Object.entries(draft)) {
      const [r, t] = key.split(':').map(Number)
      if (r > rounds || t >= tables || !values.some(Boolean)) continue
      const [ns, ew, set] = values.map(Number)
      if (![ns, ew, set].every(n => Number.isInteger(n) && n > 0) || ns > pairs || ew > pairs || (!team && set > rounds)) {
        setRound(r)
        throw Error('Проверьте номера пар и набора в туре ' + r + ' за столом ' + (t + 1) + '.')
      }
      body.push([ns, ew, set, r, t])
      usedRounds.add(r)
    }
    if (usedRounds.size !== rounds || (!team && body.length !== rounds * tables)) {
      throw Error(team ? 'Заполните хотя бы один стол в каждом туре.' : 'Заполните все столы в каждом туре.')
    }
    body.sort((a, b) => a[3] - b[3] || a[4] - b[4])
    const result = await save(JSON.stringify({ type: team ? teamType : 'howell', pairs, rounds, body,
      description: form.get('description') }))
    saved()
    return result
  }}>
    <label>Название<input name="description" placeholder="Необязательно" maxLength={100} defaultValue={source?.description}/></label>
    <label>Тип движения<select value={String(team)} onChange={e => setTeam(e.target.value === 'true')}>
      <option value="false">Парное · Хауэлл</option><option value="true">Командное круговое</option>
    </select></label>
    <div className="cols">
      <label>Количество пар<input type="number" min={team ? 4 : 2} step={2} placeholder="Чётное число" required
        value={pairCount} onChange={e => setPairs(e.target.value)}/></label>
      <label>Количество туров<input type="number" min="1" required placeholder="Например, 3"
        value={roundCount} onChange={e => { setRounds(e.target.value); setRound(1) }}/></label>
    </div>
    {ready && <>
      <small>{team ? 'Пары 1 и 2 образуют первую команду, 3 и 4 — вторую и так далее. В другом туре укажите ответный стол с тем же набором. Свободный стол оставьте пустым.'
        : 'Для каждого стола укажите номера пар и номер набора сдач от 1 до ' + rounds + '.'}</small>
      <div className="bar tour-picker">
        <button type="button" className="btn icon" disabled={round === 1} aria-label="Предыдущий тур" onClick={() => setRound(round - 1)}><ChevronLeft/></button>
        <strong>Тур {round} из {rounds}</strong>
        <button type="button" className="btn icon" disabled={round === rounds} aria-label="Следующий тур" onClick={() => setRound(round + 1)}><ChevronRight/></button>
      </div>
      <div className="template-tables">
        <div><span>Стол</span>{columns.map(label => <span key={label}>{label}</span>)}</div>
        {Array.from({ length: Math.min(tables, visible) }, (_, t) => {
          const key = slot(round, t)
          return <div key={key}><b>{t + 1}</b>{columns.map((label, i) => <input key={label} type="number" min="1"
            max={i < 2 ? pairs : team ? undefined : rounds} aria-label={label + ' · стол ' + (t + 1)}
            value={draft[key]?.[i] ?? ''} onChange={e => edit(key, i, e.target.value)}/>)}</div>
        })}
      </div>
      {visible < tables && <button className="textbtn" type="button" onClick={() => setVisible(visible + 10)}>Показать ещё столы</button>}
    </>}
    {indicator}
  </Form>
}

function TemplateDetails({ template: t, saved }: { template: Template, saved: () => void }) {
  const { api, run, show } = useUI()
  const path = templatePath + '/' + t.id
  const { data, placeholder } = useRemote<Meeting[]>(path, <Skeleton kind="table"/>)
  return <>
    <p>{typeName(t.type)} · пар — {t.pairsCount} · туров — {t.roundsCount}</p>
    {placeholder}
    {data && <>
      <Table heads={['Тур', 'Стол', 'NS', 'EW', 'Набор']}>
        {data.map(m => <tr key={slot(m.roundNumber, m.tableNumber)}><td>{m.roundNumber}</td>
          <td>{m.tableNumber + 1}</td><td>{m.ns}</td><td>{m.ew}</td><td>{m.boardSetNumber}</td></tr>)}
      </Table>
      <div className="actions">
        <button className="btn" onClick={() => show('Новое движение', <TemplateEditor source={t} meetings={data} saved={saved}/>)}>
          <Copy/>Взять за основу</button>
        {['html','json'].map(ext => <button key={ext} className="btn" onClick={() =>
          run(() => api.download(path + '/' + ext, 'movement', ext), false)}><Download/>{ext.toUpperCase()}</button>)}
      </div>
    </>}
  </>
}

export function TemplateCatalog() {
  const { dialogs, show } = useUI()
  const [params, setParams] = useSearchParams()
  const [limit, setLimit] = useState(20)
  const pairs = params.get('pairs') || ''
  const rounds = params.get('rounds') || ''
  const team = params.get('team') || ''
  const invalid = [pairs, rounds].some(value => value && (!Number.isInteger(+value) || +value < 1))
  const { data, placeholder } = useRemote<Template[]>(invalid ? undefined : templatePath + '?' + params, <Skeleton kind="templates"/>)
  useEffect(() => { document.title = 'Шаблоны движений · BridgeTournament' }, [])
  function filter(key: string, value: string) {
    const next = new URLSearchParams(params)
    if (value) next.set(key, value)
    else next.delete(key)
    setParams(next, { replace: true })
    setLimit(20)
  }
  function reset() {
    setParams({}, { replace: true })
    setLimit(20)
  }
  return <>
    <Link to="/director" className="actions textbtn"><ArrowLeft/>Мои турниры</Link>
    <div className="bar heading catalog-heading"><div><div className="eyebrow">Кабинет судьи</div><h1>Шаблоны движений</h1></div>
      <div className="actions">
        <button className="btn" onClick={() => show('Загрузка шаблона', <TemplateUpload path={templatePath} saved={reset}/>)}><Upload/>Загрузить JSON</button>
        <button className="btn solid" onClick={() => show('Новое движение', <TemplateEditor saved={reset}/>)}><Plus/>Создать движение</button>
      </div>
    </div>
    <div className="surface catalog-filters">
      <label>Количество пар<input type="number" min="1" placeholder="Любое" value={pairs} onChange={e => filter('pairs', e.target.value)}/></label>
      <label>Количество туров<input type="number" min="1" placeholder="Любое" value={rounds} onChange={e => filter('rounds', e.target.value)}/></label>
      <label>Тип движения<select value={team} onChange={e => filter('team', e.target.value)}>
        <option value="">Все типы</option><option value="false">Парное</option><option value="true">Командное</option>
      </select></label>
      <button className="textbtn" disabled={!params.size} onClick={reset}>Сбросить фильтры</button>
    </div>
    {invalid && <p className="warning">Укажите целое число больше нуля.</p>}
    {placeholder}
    {data && <>
      <div className="bar list-caption"><span>Найдено шаблонов — {data.length}</span><span>Общие и ваши личные</span></div>
      <div className="tournament-list">
        {data.slice(0, limit).map(t => <button key={t.id} className="tournament template-row"
          onClick={() => show(t.description || 'Шаблон движения', <TemplateDetails template={t} saved={reset}/>)}>
          <span className="tournament-copy"><strong>{t.description || typeName(t.type)}</strong>
            <span className="muted">{t.type === teamType ? 'Командное' : 'Парное'}{t.authorLabel && ' · ' + t.authorLabel}</span></span>
          <span>Пар — <b>{t.pairsCount}</b></span><span>Туров — <b>{t.roundsCount}</b></span>
          <span className={t.personal ? 'active-tag' : 'unit'}>{t.personal ? 'Личный' : 'Общий'}</span><ChevronRight/>
        </button>)}
      </div>
      {!data.length && <Empty>{params.size ? 'Подходящих шаблонов нет. Измените фильтры.' : 'Пока нет шаблонов. Создайте движение или загрузите файл JSON.'}</Empty>}
      {data.length > limit && <button className="btn more" onClick={() => setLimit(limit + 20)}>Показать ещё</button>}
    </>}
    {dialogs}
  </>
}
