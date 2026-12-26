import { useCallback, useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { createRoot } from 'react-dom/client'
import { BrowserRouter, Link, Navigate, useLocation, useNavigate } from 'react-router-dom'
import { ArrowLeft, ArrowRight, Check, Eye, EyeOff, LoaderCircle, LogOut, ShieldCheck } from 'lucide-react'
import { AuthError, lookup, session, submit, type Methods, type Session } from './api'
import { SiteHeader } from './SiteHeader'
import '@fontsource-variable/manrope'
import '@fontsource/pt-serif/latin-400.css'
import '@fontsource/pt-serif/cyrillic-400.css'
import '@fontsource/pt-serif/latin-700.css'
import '@fontsource/pt-serif/cyrillic-700.css'
import './style.css'
import { Director, DirectorLoading } from './director/Director'
import { Skeleton } from './Skeleton'

function TelegramIcon() {
  return <svg className="telegram" aria-hidden="true" viewBox="0 0 32 32">
    <circle fill="#279fdb" cx="16" cy="16" r="16"/>
    <path fill="white" d="M7.2 15.4 23.8 9c.8-.3 1.4.1 1.2 1.3l-2.8 13.2c-.2 1-.9 1.2-1.6.7l-6-4.4c-.5-.4-.4-.8 0-1.2l7-6.3c.4-.4.1-.6-.4-.3l-9.4 5.9c-.5.3-.9.3-1.5.1l-3.1-1c-1.1-.4-1.2-1.1 0-1.6Z"/>
  </svg>
}

function Primary({ children, busy }: { children: ReactNode, busy: boolean }) {
  return <button className="btn solid" type="submit" disabled={busy}>
    {children}{busy ? <LoaderCircle className="spinning" /> : <ArrowRight />}
  </button>
}

function Remember() {
  return <div className="remember"><ShieldCheck size={18} aria-hidden="true" />Мы запомним это устройство</div>
}

function Password({ minimum, register, label = 'Пароль' }: { minimum: number, register: boolean, label?: string }) {
  const [visible, setVisible] = useState(false)
  const title = visible ? 'Скрыть пароль' : 'Показать пароль'
  return <div className="password-field">
    <label htmlFor="password">{label}</label>
    <div className="password">
      <input id="password" name="password" required type={visible ? 'text' : 'password'}
        autoComplete={register ? 'new-password' : 'current-password'}
        placeholder={register ? `Минимум ${minimum} символов` : 'Введите пароль'}
        minLength={register ? minimum : undefined}/>
      <button type="button" aria-label={title} title={title} onClick={() => setVisible(!visible)}>
        {visible ? <EyeOff size={21}/> : <Eye size={21}/>}
      </button>
    </div>
  </div>
}

function screen(current: Session, pathname: string) {
  if (current.pending) return current.pending.stage === 'REGISTER' ? '/register' : '/login/telegram'
  if (current.profile) return pathname === '/account' || pathname.startsWith('/director/') ? pathname : '/director'
  return pathname === '/register' ? '/register' : '/login'
}

function timeLeft(end: string) {
  return Math.max(0, Math.ceil((Date.parse(end) - Date.now()) / 1000))
}

function methodHint(methods: Methods, enabled: boolean) {
  if (!methods.telegram) return 'Войдите по паролю.'
  if (!enabled) return methods.password ? 'Войдите по паролю. Telegram сейчас отключён.'
    : 'У игрока есть только вход через Telegram. Сейчас он отключён.'
  return methods.password ? 'Можно войти по паролю или через Telegram.' : 'Войдите через Telegram.'
}

type Run = (action: string, data?: object) => Promise<void>

function Account({ current, run, error, busy, clearError }: {
  current: Session, run: Run, error: string, busy: boolean, clearError: () => void
}) {
  const [mode, setMode] = useState<'account' | 'link' | 'logout'>('account')
  const profile = current.profile!
  const { password, telegram } = profile.methods
  const addPassword = !password
  const title = addPassword ? 'Установить пароль' : 'Привязать Telegram'
  const problem = error && <p className="error" role="alert">{error}</p>
  const cancel = <button className="link" disabled={busy} onClick={() => {
    clearError()
    setMode('account')
  }}>Отмена</button>

  if (mode === 'link' && !(password && telegram)) {
    return <>
      <h1>{title}</h1>
      <p className="intro">{addPassword
        ? 'С паролем вы сможете входить по фамилии и имени. Подтвердите установку пароля в своём Telegram.'
        : 'Введите текущий пароль и подтвердите привязку в Telegram. Оба способа входа останутся доступны.'}</p>
      <form onSubmit={event => {
        event.preventDefault()
        const data = new FormData(event.currentTarget)
        void run('/link', { target: addPassword ? 'PASSWORD' : 'TELEGRAM', password: data.get('password') })
      }}>
        <Password minimum={current.passwordMinLength} register={addPassword}
          label={addPassword ? 'Новый пароль' : 'Текущий пароль'}/>
        {problem}
        <Primary busy={busy}>Продолжить</Primary>
      </form>
      {cancel}
    </>
  }

  return <>
    <div className="success"><Check size={30}/></div>
    <h1>Вы вошли</h1>
    <p className="intro">Вход сохранён в этом браузере.</p>
    <div className="profile">
      <strong>{profile.surname} {profile.name}</strong>
      <span>{password && telegram ? 'Доступен вход по паролю и через Telegram'
        : profile.channel === 'PASSWORD' ? 'Вход по паролю' : 'Вход через Telegram'}</span>
    </div>
    {problem}
    {mode === 'logout' ? <>
      <p>Завершить все сеансы, включая текущий?</p>
      <button className="btn solid" disabled={busy} onClick={() => run('/logout?all=true')}>Завершить все сеансы</button>
      {cancel}
    </> : <>
      <Link to="/director" className="btn solid link-method">Мои турниры<ArrowRight size={20}/></Link>
      {current.telegramEnabled && !(password && telegram) &&
        <button className="btn link-method" disabled={busy} onClick={() => setMode('link')}>
          {title}<ArrowRight size={20}/>
        </button>}
      <button className="btn" disabled={busy} onClick={() => run('/logout')}><LogOut size={19}/>Выйти</button>
      <button className="link" disabled={busy} onClick={() => setMode('logout')}>Выйти на всех устройствах</button>
    </>}
  </>
}

function Auth() {
  const { pathname } = useLocation()
  const navigate = useNavigate()
  const [current, setCurrent] = useState<Session | null>(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [surname, setSurname] = useState('')
  const [name, setName] = useState('')
  const [methods, setMethods] = useState<Methods | null>(null)
  const [, tick] = useState(0)
  const inFlight = useRef(false)
  const initialLoad = useCallback(async () => {
    try {
      setError('')
      setCurrent(await session())
    } catch { setError('Не удаётся подключиться. Проверьте соединение и попробуйте ещё раз.') }
  }, [])

  useEffect(() => { void initialLoad() }, [initialLoad])

  const run = useCallback(async (action: string, data?: object) => {
    if (!current || inFlight.current) return
    const polling = action === '/telegram/check'
    inFlight.current = true
    if (!polling) setBusy(true)
    try {
      if (!polling) setError('')
      const status = await submit(current, action, data)
      if (polling) setError('')
      if (polling && status === 202) return
      const next = await session()
      setCurrent(next)
      if (next.profile || action.startsWith('/logout')) {
        setName('')
        setSurname('')
      }
      if (action === '/cancel') navigate(next.profile ? '/account' : '/login', { replace: true })
    } catch (failure) {
      if (failure instanceof AuthError) {
        setError(failure.message)
        if (polling || [403, 410].includes(failure.status) || (action === '/link' && [401, 409].includes(failure.status))
          || (action === '/telegram/register' && failure.status === 409)) {
          const next = await session().catch(() => null)
          setCurrent(next)
          if (next && !next.pending) navigate(next.profile ? '/account' : '/login', { replace: true })
        }
      } else {
        setError('Не удалось связаться с сервером. Проверьте соединение.')
      }
    } finally {
      inFlight.current = false
      if (!polling) setBusy(false)
    }
  }, [current, navigate])

  const pending = current?.pending
  const path = current && screen(current, pathname)
  const expired = pending && !timeLeft(pending.expiresAt)

  useEffect(() => {
    setMethods(null)
    if (!current || (path !== '/login' && path !== '/register') || !surname.trim() || !name.trim()) return
    const controller = new AbortController()
    const timer = window.setTimeout(async () => {
      try {
        const result = await lookup(current, surname.trim(), name.trim(), controller.signal)
        if (!controller.signal.aborted) setMethods(result)
      } catch {
        // Suggestions are optional. Login and registration still validate on the server.
      }
    }, 450)
    return () => {
      window.clearTimeout(timer)
      controller.abort()
    }
  }, [surname, name, current, path])

  useEffect(() => {
    if (!pending || expired) return
    const timer = window.setInterval(() => tick(n => n + 1), 1000)
    if (path !== '/login/telegram') return () => clearInterval(timer)
    const check = () => { if (!document.hidden) void run('/telegram/check') }
    const poll = window.setInterval(check, 2200)
    document.addEventListener('visibilitychange', check)
    return () => {
      clearInterval(timer)
      clearInterval(poll)
      document.removeEventListener('visibilitychange', check)
    }
  }, [pending, path, run, expired])

  useEffect(() => {
    const title = document.querySelector('h1')
    if (title && !path?.startsWith('/director')) document.title = title.textContent + ' · BridgeTournament'
  }, [pathname, path, expired])

  if (!current && !error && (pathname === '/director' || pathname.startsWith('/director/'))) {
    return <DirectorLoading pathname={pathname}/>
  }
  if (!current || !path) return <App>{error
    ? <><p role="alert">{error}</p><button className="btn solid" onClick={initialLoad}>Повторить</button></>
    : <Skeleton kind={pathname === '/register' ? 'register' : pathname === '/account' ? 'account' : 'auth'}/>}</App>

  if (pathname !== path) return <Navigate to={path} replace/>
  if (current.profile && path.startsWith('/director')) return <Director session={current}/>

  const problem = error && <p className="error" role="alert">{error}</p>
  const back = <button className="back link" disabled={busy} onClick={() => run('/cancel')}>
    <ArrowLeft size={18}/>Назад
  </button>
  const register = path === '/register'
  const telegramRegistration = pending?.stage === 'REGISTER'

  function authenticate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const details = {
      surname: String(form.get('surname')).trim(),
      name: String(form.get('name')).trim(),
      sportCategory: form.get('category') ? Number(form.get('category')) : null,
    }
    if (telegramRegistration) {
      void run('/telegram/register', details)
    } else {
      void run(register ? '/register' : '/login', { ...details, password: form.get('password') })
    }
  }

  let content: ReactNode
  if (current.profile && !pending) {
    content = <Account current={current} run={run} error={error} busy={busy} clearError={() => setError('')}/>
  } else if (expired) {
    content = <>
      <h1>Время истекло</h1>
      <p className="intro">Начните {current.profile ? 'привязку' : 'вход'} заново.</p>
      {problem}<button className="btn solid" onClick={() => run('/cancel')}>{current.profile ? 'Вернуться в профиль' : 'Вернуться ко входу'}</button>
    </>
  } else if (path === '/login/telegram') {
    const purpose = pending?.purpose
    const title = purpose === 'ADD_PASSWORD' ? 'Установка пароля'
      : purpose === 'LINK_TELEGRAM' ? 'Привязка Telegram' : 'Вход через Telegram'
    content = <>
      {back}
      <h1>{title}</h1>
      <p className="intro">Откройте Telegram и нажмите «Старт». Сверьте код в чате и подтвердите действие.</p>
      <div className="comparison">{pending?.comparison}</div>
      {current.telegramLink && <a className="btn" href={current.telegramLink} target="_blank" rel="noreferrer">
        <TelegramIcon/>Открыть Telegram
      </a>}
      {problem}
      <div className="loading" role="status"><LoaderCircle size={18} className="spinning"/>Ждём подтверждения</div>
    </>
  } else {
    const suggest = methods && (methods.telegram || (register && methods.password))
    const switchMethod = suggest && (register || !methods.password)
    const signInByPassword = () => {
      setError('')
      if (telegramRegistration) void run('/cancel')
      else navigate('/login')
    }
    content = <>
      {telegramRegistration && back}
      <h1>{register ? 'Регистрация' : 'Добро пожаловать'}</h1>
      {telegramRegistration
        ? <p className="intro">Telegram подтверждён. Укажите фамилию и имя.</p>
        : <p className="intro">
          {register ? 'Уже есть аккаунт? ' : 'Впервые здесь? '}
          <Link to={register ? '/login' : '/register'} onClick={() => setError('')}>
            {register ? 'Войти' : 'Зарегистрироваться'}
          </Link>
        </p>}
      <form key={path} onSubmit={event => {
        if (switchMethod) event.preventDefault()
        else authenticate(event)
      }}>
        <div className="names">
          <label>Фамилия<input name="surname" autoComplete="family-name" maxLength={30} placeholder="Иванов" required
            value={surname} onChange={event => { setSurname(event.target.value); setError(''); setMethods(null) }}/></label>
          <label>Имя<input name="name" autoComplete="given-name" maxLength={30} placeholder="Иван" required
            value={name} onChange={event => { setName(event.target.value); setError(''); setMethods(null) }}/></label>
        </div>
        {suggest && <div role="status" className="suggestion">
          {register ? 'Такой игрок уже зарегистрирован. ' : ''}
          {methodHint(methods, current.telegramEnabled)}
        </div>}
        {switchMethod ? <>
          {methods.password && <button className="btn solid" type="button" disabled={busy} onClick={signInByPassword}>
            Войти по паролю<ArrowRight size={20}/>
          </button>}
          {methods.telegram && current.telegramEnabled &&
            <button type="button" className="btn" disabled={busy} onClick={() => run('/telegram')}>
              <TelegramIcon/>Войти через Telegram
            </button>}
          {problem}
        </> : <>
          {!telegramRegistration && <Password minimum={current.passwordMinLength} register={register}/>}
          {register && <label><span>Спортивный разряд <span className="optional">необязательно</span></span>
            <input name="category" type="number" step="0.1" min="-5" max="5" placeholder="От −5 до 5"/>
          </label>}
          {problem}
          <Primary busy={busy}>{register ? 'Создать аккаунт' : 'Войти'}</Primary>
        </>}
      </form>
      {!switchMethod && current.telegramEnabled && !telegramRegistration && <>
        <div className="divider">или</div>
        <button className="btn" disabled={busy} onClick={() => run('/telegram')}>
          <TelegramIcon/>{register ? 'Регистрация через Telegram' : 'Войти через Telegram'}
        </button>
      </>}
      <Remember/>
    </>
  }

  return <App>{content}</App>
}

function App({ children }: { children: ReactNode }) {
  return <div className="auth">
    <SiteHeader home="/"/>
    <main className="wrap surface">{children}</main>
  </div>
}

createRoot(document.getElementById('root')!).render(<BrowserRouter><Auth/></BrowserRouter>)
