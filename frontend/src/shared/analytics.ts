declare global {
  interface Window {
    gtag?: (...args: unknown[]) => void
  }
}

// index.html의 태그는 운영에서만 window.gtag를 만든다. 없으면 아무것도 하지 않는다
export const gtag = (...args: unknown[]) => window.gtag?.(...args)
