import React from 'react'
import { AlertTriangle, RotateCcw } from 'lucide-react'

export default class ErrorBoundary extends React.Component {
  constructor(props) {
    super(props)
    this.state = { hasError: false, error: null }
  }

  static getDerivedStateFromError(error) {
    return { hasError: true, error }
  }

  render() {
    if (this.state.hasError) {
      return (
        <div className="z-card max-w-lg mx-auto my-12 text-center">
          <div className="mx-auto flex h-11 w-11 items-center justify-center rounded-full" style={{ background: 'var(--color-danger-soft)', color: 'var(--color-danger)' }}>
            <AlertTriangle className="h-5 w-5" />
          </div>
          <h2 className="z-card-title mt-4">Something went wrong rendering this view</h2>
          <p className="z-card-subtitle mt-1.5">
            {this.state.error?.message || 'Unexpected client rendering error.'}
          </p>
          <button
            onClick={() => this.setState({ hasError: false, error: null })}
            className="z-btn z-btn-primary mt-4"
          >
            <RotateCcw className="h-3.5 w-3.5" /> Reload View
          </button>
        </div>
      )
    }
    return this.props.children
  }
}
