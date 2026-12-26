import React from 'react'

export function BrandLogo() {
  return (
    <div className="z-brand">
      <div className="z-brand-mark">
        <svg viewBox="0 0 24 24" className="h-4 w-4" fill="none" stroke="currentColor" strokeWidth="2.1" strokeLinecap="round" strokeLinejoin="round">
          <path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z" />
          <path d="M19 3v4" />
          <path d="M21 5h-4" />
        </svg>
      </div>
      <div className="z-brand-text">
        <span className="z-brand-title">Zippto Night Owl</span>
        <span className="z-brand-sub">Enterprise Platform</span>
      </div>
    </div>
  )
}
