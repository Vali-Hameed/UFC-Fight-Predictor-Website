import type { Metadata } from "next";

export const metadata: Metadata = {
  title: "UFC Fighters Directory, Rankings & Stats | FightPicks",
  description:
    "Browse current UFC champions, Top 15 division rankings, Pound-for-Pound leaders, Tale of the Tape physical stats, UFC records, and complete fight logs.",
  alternates: {
    canonical: "/fighters",
  },
  openGraph: {
    title: "UFC Fighters Directory, Rankings & Stats | FightPicks",
    description:
      "Search UFC fighters by name, nickname, or weight class. View champions, Top 15 rankings, records, and fight histories.",
    url: "https://fightpicks.net/fighters",
  },
};

export default function FightersLayout({ children }: { children: React.ReactNode }) {
  return <>{children}</>;
}
