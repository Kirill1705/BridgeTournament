import type { ReactNode } from 'react'
import { Link } from 'react-router-dom'

export function SiteHeader({ home, children }: { home: string, children?: ReactNode }) {
  return <header className="mast"><div className="wrap">
    <Link className="brand" to={home}>
      <svg viewBox="-48 -48 96 96" aria-hidden="true">
        <path d="M0 -46C-10 -25 -43 -14 -43 11 C-43 34 -15 39 -4 20 Q-4 34 -17 44 H17 Q4 34 4 20 C15 39 43 34 43 11 C43 -14 10 -25 0 -46Z" fill="currentColor"/>
        <path d="M0 -17 11 0 0 17 -11 0Z" fill="#0c493e"/>
      </svg>
      BridgeTournament
    </Link>
    {children}
  </div></header>
}
