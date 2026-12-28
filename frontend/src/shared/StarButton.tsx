import { FAV_MAX, toggleFavorite, useFavorites } from './favorites.ts'
import { showToast } from './toast.ts'

export function StarButton({ code, name }: { code: string; name: string }) {
  const onClick = () => {
    if (toggleFavorite(code) === 'full') showToast(`관심 종목은 ${FAV_MAX}개까지 담을 수 있습니다.`)
  }
  return (
    <button
      type="button"
      className="star"
      aria-pressed={useFavorites().includes(code)}
      aria-label={`${name} 관심 종목`}
      onClick={onClick}
    >
      <svg viewBox="0 0 20 20">
        <path d="M10 2.2l2.4 5 5.4.7-4 3.8 1 5.4-4.8-2.6-4.8 2.6 1-5.4-4-3.8 5.4-.7z" />
      </svg>
    </button>
  )
}
