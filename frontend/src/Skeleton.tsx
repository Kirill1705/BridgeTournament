import './skeleton.css'

export type SkeletonKind = 'line' | 'choices' | 'auth' | 'register' | 'account' | 'tournaments' | 'catalog' |
  'templates' | 'desk' | 'movement' | 'board' | 'table' | 'drafts' | 'teamTable' | 'protocols'

function Bar({ width = '100%', height = '.85rem' }: { width?: string, height?: string }) {
  return <span className="skeleton-bar" style={{ width, height }}/>
}

function Field() {
  return <div className="skeleton-copy"><Bar width="38%"/><Bar height="2.9rem"/></div>
}

function Heading() {
  return <div className="bar"><Bar width="42%" height="1.7rem"/><Bar width="32%" height="2.7rem"/></div>
}

function Copy() {
  return <div className="skeleton-copy"><Bar width="74%" height="1.1rem"/><Bar width="52%"/></div>
}

function List({ templates = false }: { templates?: boolean }) {
  return <>
    <div className="bar list-caption"><Bar width="24%"/><Bar width="22%"/></div>
    <div className="tournament-list">
      {[0, 1, 2, 3].map(i => <div key={i} className={templates ? 'tournament template-row' : 'tournament'}>
        {!templates && <span className="suit-tile"/>}
        <div className="tournament-copy"><Copy/></div>
        <span className={templates ? '' : 'meta'}><Bar width={templates ? '4rem' : '9rem'}/></span>
        {templates && <Bar width="4rem"/>}
        <Bar width="5.5rem" height="1.7rem"/>
      </div>)}
    </div>
  </>
}

function Grid({ layout = 'scores' }: { layout?: 'scores' | 'schedule' | 'protocol' | 'drafts' | 'teams' }) {
  const columns = { scores: 4, schedule: 7, protocol: 9, drafts: 3, teams: 3 }[layout]
  return <div className={'table-box skeleton-table ' + layout}>
    {Array.from({ length: layout === 'protocol' ? 4 : 6 }, (_, row) =>
      <div key={row}>{Array.from({ length: columns }, (_, col) =>
        <Bar key={col} width={['74%', '94%', '62%'][(row + col) % 3]}/>)}</div>)}
  </div>
}

function Board() {
  return <div className="board-layout">
    <div className="deal-card">
      <div className="deal-meta">{[0, 1, 2, 3].map(i => <Copy key={i}/>)}</div>
      <div className="hands">
        {['N', 'W', 'E', 'S'].map((side, i) => <div key={side} className="seat" data-dir={side}>
          {[0, 1, 2, 3].map(j => <Bar key={j} width={['72%', '48%', '85%', '62%'][(i + j) % 4]}/>)}
        </div>)}
        <div className="compass"/>
      </div>
      <div className="bar"><Bar width="48%" height="2.7rem"/><Bar width="43%"/></div>
    </div>
    <div className="board-results"><Heading/><Grid layout="protocol"/></div>
  </div>
}

function Section({ tab }: { tab?: string }) {
  switch (tab) {
    case 'boards': return <><Heading/><Bar height="2.9rem"/>
      <div className="board-grid">{Array.from({ length: 12 }, (_, i) =>
        <div className="surface" key={i}><Copy/></div>)}</div></>
    case 'participants': return <><Heading/><Bar height="2.9rem"/>
      <div className="surface rows">{[0, 1, 2, 3].map(i =>
        <div className="pair-row" key={i}><Copy/><Copy/></div>)}</div></>
    case 'settings':
    case 'teams': return <><Heading/>{[0, 1, 2].map(i =>
      <div key={i} className="surface">{tab === 'settings' ? <Field/> : <Copy/>}<Bar width="32%" height="2rem"/></div>)}</>
    case 'movement': return <><Heading/><Bar width="80%" height="2.7rem"/>
      <div className="surface lineup"><Field/><Field/><Field/></div><Grid layout="schedule"/></>
    case 'results': return <><Heading/><Bar width="70%" height="2.7rem"/><Heading/><Grid/></>
    default: return <>
      <div className="surface progress-card"><Bar width="42%" height="1.5rem"/>
        <ol className="steps">{[0, 1, 2, 3].map(i => <li key={i}><b/><Bar width="75%"/></li>)}</ol>
        <Bar width="12rem" height="2.7rem"/>
      </div>
      <div className="stats">{[0, 1, 2].map(i => <div key={i} className="surface"><Bar width="65%"/><Bar width="35%" height="1.8rem"/></div>)}</div>
      <div className="surface"><Bar width="43%" height="1.5rem"/>{[0, 1, 2].map(i =>
        <div key={i} className="detail"><Bar width="66%"/><Bar width="54%"/></div>)}</div>
    </>
  }
}

function Shape({ kind, tab }: { kind: SkeletonKind, tab?: string }) {
  switch (kind) {
    case 'auth':
    case 'register': return <div className="skeleton-stack">
      <Copy/><div className="names"><Field/><Field/></div><Field/>
      {kind === 'register' && <Field/>}<Bar height="3rem"/><Bar height="3rem"/><Bar width="60%"/>
    </div>
    case 'account': return <div className="skeleton-stack"><Copy/><Copy/><Bar height="3rem"/><Bar height="3rem"/></div>
    case 'tournaments': return <><div className="heading"><Heading/></div>
      <div className="bar filters"><div className="searchbox"><Bar height="2.9rem"/></div><Bar width="11rem" height="2.9rem"/></div>
      <List/></>
    case 'catalog': return <><Bar width="9rem"/><div className="heading catalog-heading"><Heading/></div>
      <div className="surface catalog-filters"><Field/><Field/><Field/><Bar width="7rem"/></div><List templates/></>
    case 'templates': return <List templates/>
    case 'desk': return <>
      <div className="actions desk-title"><Bar width="min(24rem, 76%)" height="2.5rem"/><Bar width="5rem" height="1.8rem"/></div>
      <div className="layout">
        <div className="skeleton-menu">{[0, 1, 2, 3, 4, 5, 6].map(i => <Bar key={i} width={i ? '74%' : '100%'} height={i ? '1rem' : '3rem'}/>)}</div>
        <div className="workspace"><Section tab={tab}/></div>
      </div>
    </>
    case 'movement': return <div className="workspace"><Section tab="movement"/></div>
    case 'board': return <Board/>
    case 'table': return <Grid/>
    case 'drafts': return <Grid layout="drafts"/>
    case 'teamTable': return <Grid layout="teams"/>
    case 'protocols': return <div className="skeleton-stack">{[0, 1, 2, 3].map(i =>
      <div className="surface" key={i}><Bar width="44%" height="1.25rem"/></div>)}</div>
    case 'choices': return <div className="skeleton-copy"><Copy/><Copy/></div>
    case 'line': return <Bar width="66%"/>
  }
}

export function Skeleton({ kind = 'line', tab }: { kind?: SkeletonKind, tab?: string }) {
  return <div role="status" aria-label="Загрузка" className="skeleton">
    <div aria-hidden="true"><Shape kind={kind} tab={tab}/></div>
  </div>
}
