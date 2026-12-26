import { useEffect, useMemo, useRef, useState } from 'react'
import { Link, Navigate, useLocation, useNavigate, useSearchParams } from 'react-router-dom'
import { ArrowLeft, ArrowRight, ArrowUpDown, ChevronDown, ChevronRight, CircleUserRound, Club, Diamond, Heart, Layers3,
  LayoutDashboard, Menu, Plus, Settings2, Spade, Trophy, Users, UsersRound } from 'lucide-react'
import { Skeleton } from '../Skeleton'
import type { Session } from '../api'
import { SiteHeader } from '../SiteHeader'
import { Api, deskPath, fullName, indexPath, scoring, states, td, title, type Desk, type Index, type Roster, type Stage } from './model'
import { ControlsProvider, Empty, Form, SearchBox, Status, useDesk, useRemote, useUI, Workspace } from './ui'
import { Participants, Teams } from './Participants'
import { Movement } from './Movement'
import { TemplateCatalog, templatePath } from './TemplateCatalog'
import { Boards } from './Boards'
import { Results } from './Results'
import './director.css'

const tabs = [
  ['overview', 'Обзор', LayoutDashboard, Overview],
  ['participants', 'Участники', Users, Participants],
  ['teams', 'Команды', UsersRound, Teams],
  ['movement', 'Движение', ArrowUpDown, Movement],
  ['boards', 'Сдачи', Layers3, Boards],
  ['results', 'Результаты', Trophy, Results],
  ['settings', 'Настройки', Settings2, Settings],
] as const
const stages = Object.keys(states) as Stage[]
const date = new Intl.DateTimeFormat('ru', { day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' })
const destination = (id: string) => '/director/' + id + '/overview'
const suit = [Spade, Heart, Diamond, Club]

export function DirectorLoading({ pathname }: { pathname: string }) {
  const [, , section, tab] = pathname.split('/')
  const catalog = pathname === templatePath || pathname === templatePath + '/'
  return <div className="director">
    <SiteHeader home="/director"/>
    <div className="wrap page">
      <Skeleton kind={catalog ? 'catalog' : section ? 'desk' : 'tournaments'} tab={tab}/>
    </div>
  </div>
}

export function Director({ session }: { session: Session }) {
  const { pathname } = useLocation()
  const [, , section = '', tab] = pathname.split('/')
  const catalog = pathname === templatePath || pathname === templatePath + '/'
  const id = catalog ? '' : section
  const api = useMemo(() => new Api(session, id), [session, id])
  const user = session.profile!
  return <div className="director">
    <SiteHeader home="/director">
      <Link className="account-link" to="/account" title="Профиль и выход"><CircleUserRound/><span>{fullName(user)}</span></Link>
    </SiteHeader>
    <div className="wrap page">
      <ControlsProvider api={api} key={catalog ? templatePath : id}>
        {catalog ? <TemplateCatalog/> : id ? <TournamentDesk tab={tab}/> : <TournamentList/>}
      </ControlsProvider>
    </div>
  </div>
}

function TournamentList() {
  const { api, show, dialogs } = useUI()
  const { data, placeholder } = useRemote<Index>(indexPath, <Skeleton kind="tournaments"/>)
  const [params, setParams] = useSearchParams()
  const [limit, setLimit] = useState(20)
  const query = params.get('q') || ''
  const stage = params.get('status') || ''
  const navigate = useNavigate()
  useEffect(() => { document.title = 'Мои турниры · BridgeTournament' }, [])
  function filter(key: string, value: string) {
    setLimit(20)
    const next = new URLSearchParams(params)
    if (value) next.set(key, value)
    else next.delete(key)
    setParams(next, { replace: true })
  }
  if (!data) return placeholder
  const { items } = data
  const tokens = query.toLowerCase().trim().split(/\s+/)
  const filtered = items.filter(t => (!stage || stage === t.status) &&
    tokens.every(word => [title(t), ...t.directors.map(fullName)].some(v => v.toLowerCase().includes(word))))

  function create() {
    show('Новый турнир', <Form label="Создать турнир" submit={async form => {
      const { id } = await api.request<{id: string}>(indexPath, 'POST', { name: form.get('name'), countType: form.get('scoring') })
      navigate(destination(id))
    }}>
      <label>Название<input name="name" required pattern={'.*\\S.*'} placeholder="Например, Весенний кубок"/></label>
      <label>Подсчёт очков<select name="scoring"><option value="IMP">IMP · импы</option><option value="MP">MP · матчпойнты</option></select></label>
    </Form>)
  }

  return <>
    <div className="bar heading"><div><div className="eyebrow">Кабинет судьи</div><h1>Мои турниры</h1></div>
      <div className="actions">
        <Link className="btn" to={templatePath}><ArrowUpDown/>Шаблоны движений</Link>
        <button className="btn solid" onClick={create}><Plus/>Новый турнир</button>
      </div>
    </div>
    {items.length > 0 ? <>
      <div className="bar filters">
        <SearchBox label="Название турнира или фамилия судьи" value={query} set={value => filter('q', value)}/>
        <select aria-label="Статус" value={stage} onChange={e => filter('status', e.target.value)}>
          <option value="">Все статусы</option>{stages.map(s => <option key={s} value={s}>{states[s]}</option>)}
        </select>
      </div>
      <div className="bar list-caption"><span>Найдено {filtered.length} из {items.length}</span><span>Сначала новые</span></div>
      <div className="tournament-list">
        {filtered.slice(0, limit).map(t => {
          const Suit = suit[parseInt(t.id[0], 16) % suit.length]
          return <Link key={t.id} className="tournament" to={destination(t.id)}>
            <span className="suit-tile"><Suit/></span>
            <span className="tournament-copy"><strong>{title(t)}</strong>
              <span className="muted">{t.directors.map(fullName).join(', ')}</span></span>
            <span className="meta"><time dateTime={t.createdAt}>{date.format(new Date(t.createdAt))}</time> · {t.countType}</span>
            <Status stage={t.status}/><ChevronRight/>
          </Link>
        })}
      </div>
      {filtered.length > limit && <button className="btn more" onClick={() => setLimit(n => n + 20)}>Показать ещё</button>}
      {!filtered.length && <Empty>Совпадений нет. <button className="textbtn" onClick={() => setParams({})}>Сбросить фильтры</button></Empty>}
    </> : <div className="welcome">
      <div><h2>Пока нет турниров</h2>
        <p>Создайте первый турнир или попросите действующего судью добавить вас в состав судей.</p>
      </div>
      <div className="mini-cards" aria-hidden="true"><span>♣</span><span>♥</span><span>♠</span></div>
    </div>}
    {dialogs}
  </>
}

function SectionMenu({ id, active }: { id: string, active: typeof tabs[number] }) {
  const [open, setOpen] = useState(false)
  const toggle = useRef<HTMLButtonElement>(null)
  function close() {
    if (open) toggle.current?.focus({ preventScroll: true })
    setOpen(false)
  }
  return <nav aria-label="Судейство" onKeyDown={event => { if (event.key === 'Escape') close() }}>
    <button className="section-toggle" ref={toggle} aria-expanded={open} aria-controls="desk-sections"
      onClick={() => setOpen(!open)}><Menu/>Разделы<span>{active[1]}</span><ChevronDown/></button>
    <div id="desk-sections">
      {tabs.map(([key, label, Icon]) => <Link key={key} aria-current={key === active[0] ? 'page' : undefined}
        to={'/director/' + id + '/' + key} onClick={close}><Icon/>{label}</Link>)}
    </div>
  </nav>
}

function TournamentDesk({ tab }: { tab: string }) {
  const { api, dialogs } = useUI()
  const { data, placeholder } = useRemote<Desk>(deskPath, <Skeleton kind="desk" tab={tab}/>)
  const active = tabs.find(([key]) => key === tab)
  useEffect(() => {
    if (data && active) document.title = active[1] + ' · ' + title(data.tournament) + ' · BridgeTournament'
  }, [active, data])
  if (!active) return <Navigate to={destination(api.id)} replace/>
  const Panel = active[3]
  const back = <Link to="/director" className="actions textbtn"><ArrowLeft/>Мои турниры</Link>
  if (!data) return <>{back}{placeholder}</>
  const t = data.tournament
  return <Workspace.Provider value={data}>
    <div className="bar">{back}</div>
    <div className="actions desk-title"><h1>{title(t)}</h1><span className="unit">{scoring(t.countType)}</span><Status stage={t.status}/></div>
    <div className="layout">
      <SectionMenu id={api.id} active={active}/>
      <section className="workspace"><Panel/></section>
    </div>
    {dialogs}
  </Workspace.Provider>
}

const transition = {
  CREATED: ['Начать турнир', 'start', 'start'],
  STARTED: ['Опубликовать предварительные итоги', 'publish_preliminary', 'publish-results'],
  PRELIMINARY_RESULTS: ['Завершить турнир', 'finish', 'finish'],
} as const

function Overview() {
  const { tournament: t, roster, directors, boards } = useDesk()
  const { api, ask, run, busy } = useUI()
  const step = stages.indexOf(t.status)
  const next = t.status !== 'FINISHED' && transition[t.status]
  async function advance() {
    if (!next) return
    const [label, check, path] = next
    const ready = await api.request<{ warnings: string[], blockers: string[], roster: Roster }>(
      '/tournaments/' + api.id + '/readiness?transition=' + check)
    if (ready.blockers.length) throw Error(ready.blockers.join(' '))
    await ask({ title: label + '?', accept: label, content: <>
      <p>{title(t)} · пар в составе — {ready.roster.pairs.length}.</p>
      {ready.roster.playersWithOutPair.length > 0 && <p>Без пары — {ready.roster.playersWithOutPair.map(fullName).join(', ')}.</p>}
      {ready.warnings.map(w => <p key={w} className="warning">{w}</p>)}
      <p>{step === 2 ? 'После завершения можно исправлять записанные результаты, но новые вносить нельзя.'
        : 'Игроки с включёнными уведомлениями получат сообщение о смене статуса.'}</p>
    </> })
    await api.request(td + '/' + path + '?tournamentId=' + api.id, 'POST')
    return 'Статус турнира изменён'
  }
  return <>
    <div className="surface progress-card">
      <h2>Ход турнира</h2>
      <ol className="steps">{stages.map((s, i) => <li key={s} className={i < step ? 'done' : i === step ? 'here' : ''}>
        <b>{i < step ? '✓' : i + 1}</b>{states[s]}</li>)}</ol>
      <div className="actions">{next
        ? <button className="btn solid" disabled={busy} onClick={() => run(advance)}>{next[0]}<ArrowRight/></button>
        : <Link className="btn solid" to={'/director/' + api.id + '/results'}>Итоговые результаты<ArrowRight/></Link>}
        {step === 1 && t.hasSchedule && !boards.some(b => b.approved || b.pending) && <button className="btn" disabled={busy} onClick={() => run(async () => {
          await ask({ title: 'Отменить старт?', content: 'Расписание будет удалено. Это возможно, пока нет результатов и черновиков.', accept: 'Отменить старт', danger: true })
          await api.request(td + '/cancel-start', 'POST')
          return 'Турнир возвращён к подготовке'
        })}>Отменить старт</button>}</div>
    </div>
    <div className="stats">
      {[[roster.pairs.length, 'Пар', 'participants'], [boards.length, 'Сдач', 'boards'],
        [boards.reduce((n,b) => n + b.approved, 0), 'Результатов', 'results']].map(([n, label, path]) =>
        <Link key={label} to={'/director/' + api.id + '/' + path}><span>{label}</span><strong>{n}</strong><ChevronRight/></Link>)}
    </div>
    <div className="surface"><h2>Сведения о турнире</h2>
      <div className="detail"><span>Судьи</span><b>{directors.map(fullName).join(', ')}</b></div>
      <div className="detail"><span>Движение</span><b>{t.hasSchedule ? t.teamMovement ? 'Командное' : 'По расписанию' : 'Свободная игра'}</b></div>
      <div className="detail"><span>Участники без пары</span><b>{roster.playersWithOutPair.map(fullName).join(', ') || 'Нет'}</b></div>
    </div>
  </>
}

function Settings() {
  const { settings } = useDesk()
  const { api } = useUI()
  const [drafts, setDrafts] = useState<Record<string, string | undefined>>({})
  const edit = (key: string, value?: string) => setDrafts(previous => ({ ...previous, [key]: value }))
  return <>
    <h2>Настройки турнира</h2>
    {settings.map(s => <div key={s.key} className="surface">
      <Form label="Сохранить" submit={async form => {
        await api.request(td + '/settings/' + s.key, 'PUT', { value: form.get('setting') })
        edit(s.key)
        return 'Настройка сохранена'
      }}>
        <label>{s.title}{typeof s.value === 'boolean' ?
          <select name="setting" value={drafts[s.key] ?? String(s.value)} onChange={e => edit(s.key, e.target.value)}>
            <option value="false">Выключена</option><option value="true">Включена</option></select> :
          <input required name="setting" inputMode="decimal" value={drafts[s.key] ?? Number((s.value * 100).toFixed(10))}
            onChange={e => edit(s.key, e.target.value)}/>}</label>
        {typeof s.value === 'number' && <p className="muted">В процентах, от 0 до 50, не включая 50.</p>}
      </Form>
    </div>)}
  </>
}
