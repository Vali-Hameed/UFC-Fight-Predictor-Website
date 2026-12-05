"use client";

import { useState } from "react";

function getInitials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return "?";
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return `${parts[0][0]}${parts[parts.length - 1][0]}`.toUpperCase();
}

export function FighterHeroAvatar({
  name,
  photoUrl,
}: {
  name: string;
  photoUrl: string | null;
}) {
  const [failed, setFailed] = useState(false);

  if (!photoUrl || failed) {
    return (
      <div className="flex h-32 w-32 sm:h-36 sm:w-36 shrink-0 items-center justify-center rounded-full border-2 border-white/15 bg-white/10 text-3xl font-bold text-white/80">
        {getInitials(name)}
      </div>
    );
  }

  return (
    // eslint-disable-next-line @next/next/no-img-element
    <img
      src={photoUrl}
      alt={name}
      onError={() => setFailed(true)}
      className="h-32 w-32 sm:h-36 sm:w-36 shrink-0 rounded-full border-2 border-gold/40 bg-black/50 object-cover object-top shadow-lg"
    />
  );
}
