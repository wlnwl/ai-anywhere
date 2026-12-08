export function BrandMark({ className = 'brand-mark', size = 48 }: { className?: string; size?: number }) {
  return <img className={className}
    src="/icons/ai-anywhere-96.webp"
    srcSet="/icons/ai-anywhere-32.png 32w, /icons/ai-anywhere-96.webp 96w, /icons/ai-anywhere-192.webp 192w"
    sizes={`${size}px`} alt="" width={size} height={size} />;
}
