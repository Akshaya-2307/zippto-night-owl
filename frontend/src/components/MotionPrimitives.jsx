import React, { useEffect, useRef, useState } from 'react'
import { motion, animate } from 'framer-motion'

export const EASE_ENTERPRISE = [0.22, 1, 0.36, 1]

export function PageTransition({ children, className = '' }) {
  return (
    <motion.div
      initial={{ opacity: 0, y: 8 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.28, ease: EASE_ENTERPRISE }}
      className={className}
    >
      {children}
    </motion.div>
  )
}

export function StaggerGrid({ children, className = 'z-grid-12' }) {
  return (
    <motion.div
      initial="hidden"
      animate="visible"
      variants={{
        hidden: {},
        visible: { transition: { staggerChildren: 0.04 } },
      }}
      className={className}
    >
      {children}
    </motion.div>
  )
}

export function StaggerItem({ children, className = 'z-col-3' }) {
  return (
    <motion.div
      variants={{
        hidden: { opacity: 0, y: 10 },
        visible: {
          opacity: 1,
          y: 0,
          transition: { duration: 0.26, ease: EASE_ENTERPRISE },
        },
      }}
      className={className}
    >
      {children}
    </motion.div>
  )
}

export function RevealSection({ children, className = '', delay = 0 }) {
  return (
    <motion.div
      initial={{ opacity: 0, y: 12 }}
      whileInView={{ opacity: 1, y: 0 }}
      viewport={{ once: true, amount: 0.05 }}
      transition={{ duration: 0.34, delay, ease: EASE_ENTERPRISE }}
      className={className}
    >
      {children}
    </motion.div>
  )
}

export function AnimatedNumber({ value, formatter }) {
  const num = Number(value)
  const isValid = value !== null && value !== undefined && !Number.isNaN(num)
  const prevRef = useRef(isValid ? num : 0)
  const [display, setDisplay] = useState(isValid ? num : 0)

  useEffect(() => {
    if (!isValid) return
    const from = prevRef.current === num ? 0 : prevRef.current
    const controls = animate(from, num, {
      duration: 0.52,
      ease: EASE_ENTERPRISE,
      onUpdate: (latest) => setDisplay(latest),
      onComplete: () => {
        prevRef.current = num
      },
    })
    return () => controls.stop()
  }, [num, isValid])

  if (!isValid) return <>{value ?? '—'}</>
  return <>{formatter ? formatter(display) : Math.round(display).toLocaleString('en-IN')}</>
}
