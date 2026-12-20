const suits = {
  spade: 'M0 -46C-10 -25 -43 -14 -43 11 C-43 34 -15 39 -4 20 Q-4 34 -17 44 H17 Q4 34 4 20 C15 39 43 34 43 11 C43 -14 10 -25 0 -46Z',
  heart: 'M0 43C-9 24 -44 4 -44 -18 C-44 -46 -12 -51 0 -30 C12 -51 44 -46 44 -18 C44 4 9 24 0 43Z',
  club: 'M-14 -7C-39 -42 12 -61 21 -30 Q24 -18 14 -7 C46 -21 56 19 34 29 Q15 37 4 16 Q4 33 17 44H-17Q-4 33 -4 16 C-22 49 -56 19 -40 0 Q-31 -13 -14 -7Z',
  diamond: 'M0 -48Q14 -21 36 0Q15 20 0 48Q-15 20 -36 0Q-14 -21 0 -48Z',
}

type Suit = keyof typeof suits

export function Brand() {
  return <div className="brand">
    <svg viewBox="-48 -48 96 96" aria-hidden="true">
      <path d={suits.spade} fill="currentColor"/>
      <path d="M0 -17 11 0 0 17 -11 0Z" fill="#0c493e"/>
    </svg>
    BridgeTournament
  </div>
}

function Ornament() {
  return <g transform="translate(0 1)">
    <path d={suits.spade} fill="#143d34" transform="scale(1.76)" />
    <g fill="none" stroke="#ceb27a" strokeWidth="1.25">
      <path d={suits.spade} transform="translate(0 1) scale(1.6)" strokeWidth=".75"/>
      <path d="M0 -58V60 M-6 -44Q0 -49 0 -58Q0 -49 6 -44" />
      {[-1, 1].map(side => <g key={side} transform={`scale(${side} 1)`}>
        <path d="M0 37Q8 19 26 10C50 -2 57 13 54 24C50 39 30 33 34 22Q36 17 41 20"/>
        <path d="M0 -36C4 -18 27 -30 29 -15C31 0 12 -1 16 -11Q18 -15 22 -12"/>
        <path d="M0 25Q9 8 7 -14M1 42Q22 21 24 11M1 29Q23 -1 39 -6"/>
        <path d="M8 3Q9 -5 3 -12Q-1 -5 8 3M8 11Q16 10 18 2Q10 1 8 11M10 28Q24 28 26 19Q20 18 10 28M23 39Q32 37 32 29Q25 30 23 39M31 -2Q35 -14 46 -9Q44 -4 31 -2" fill="#ceb27a"/>
        <path d="M48 5Q63 7 61 24M34 42Q55 49 61 28M9 49Q19 40 19 34"/>
        <circle cx="41" cy="21" r="2" fill="#ceb27a"/>
        <circle cx="12" cy="-22" r="1.8" fill="#ceb27a"/>
        <circle cx="14" cy="34" r="1.8" fill="#ceb27a"/>
      </g>)}
    </g>
    <path d="M0 -26 5 -19 0 -11 -5 -19ZM0 42 3 55 0 64 -3 55Z" fill="#f3d9a1"/>
  </g>
}

function Ace({ suit, angle }: { suit: Suit, angle: number }) {
  const ink = suit === 'heart' || suit === 'diamond' ? '#c13939' : '#153a32'
  return <g transform={`rotate(${angle} 0 228)`} className="ace">
    <rect x="-108" y="-161" width="216" height="315" rx="13" fill="#cdbc9c"/>
    <rect x="-108" y="-164" width="216" height="315" rx="13" fill="url(#paper)" stroke="#fffbec" strokeWidth="1.5"/>
    <rect x="-98" y="-154" width="196" height="295" rx="8" fill="none" stroke="#cdbb92" strokeWidth=".9"/>
    {suit === 'spade' ? <Ornament/> : <path d={suits[suit]} fill={ink} transform="scale(1.45)"/>}
    {[0, 180].map(rotation => <g key={rotation} transform={`translate(0 -6) rotate(${rotation})`}>
      <text x="-76" y="-101" fontFamily="PT Serif, serif" fontSize="41" textAnchor="middle" fill={ink}>A</text>
      <path d={suits[suit]} fill={ink} transform="translate(-76 -83) scale(.3)"/>
      <path d="M-78 -57V93Q-78 114 -56 114H32" stroke="#bd9b5b" strokeWidth=".9" fill="none"/>
      <path d="M-78 -62l2.4 4.8 -2.4 4.8 -2.4 -4.8Z M28 114l5 -2.5 5 2.5 -5 2.5Z" fill="#bd9b5b"/>
      <path d="M-83 91Q-76 99 -86 105Q-78 108 -84 121Q-67 114 -65 126Q-60 112 -54 120 M-70 96Q-71 108 -58 106Q-68 100 -70 96Z" stroke="#bd9b5b" fill="none" strokeWidth="1"/>
    </g>)}
  </g>
}

export function Cards() {
  return <svg className="illustration" viewBox="-360 -330 720 660" aria-hidden="true">
    <defs>
      <linearGradient id="paper" x2=".95" y2="1">
        <stop stopColor="#fffef5"/>
        <stop offset=".48" stopColor="#fff9e9"/>
        <stop offset="1" stopColor="#eee3c9"/>
      </linearGradient>
      <path id="star" d="M0 -21 Q1 0 14 0 Q1 0 0 21 Q-1 0 -14 0 Q-1 0 0 -21"/>
    </defs>
    <g fill="none" stroke="#d8bb7e">
      <circle r="291" opacity=".3"/>
      <circle r="282" opacity=".18"/>
      <circle r="245" opacity=".32" strokeDasharray="1 9" strokeWidth="2"/>
      {Array.from({ length: 72 }, (_, i) =>
        <path key={i} transform={`rotate(${i * 5})`} d={i % 3 ? 'M0 -277v5' : 'M0 -280v13'} opacity=".34"/>)}
      {[0,90,180,270].map(angle =>
        <g key={angle} transform={`rotate(${angle})`}>
          <path d="M0 -310 8 -291 0 -272 -8 -291Z" fill="#104c40"/>
          <path d="M0 -301 3 -291 0 -281 -3 -291Z" fill="#d8bb7e"/>
        </g>)}
    </g>
    <g fill="#e1c387">
      <use href="#star" transform="translate(-208 -182) scale(.96)"/>
      <use href="#star" transform="translate(-184 -199) scale(.4)"/>
      <use href="#star" transform="translate(193 -158) scale(.58)"/>
      <use href="#star" transform="translate(204 173) scale(1.12)"/>
      <use href="#star" transform="translate(227 151) scale(.43)"/>
      <use href="#star" transform="translate(-184 165) scale(.5)"/>
      <use href="#star" transform="translate(19 -223) scale(.5)"/>
    </g>
    <g transform="translate(-4 -17)">
      <Ace suit="diamond" angle={-32}/>
      <Ace suit="club" angle={-12}/>
      <Ace suit="heart" angle={8}/>
      <Ace suit="spade" angle={28}/>
    </g>
  </svg>
}
