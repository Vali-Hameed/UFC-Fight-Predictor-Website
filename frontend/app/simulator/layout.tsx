import type { Metadata } from "next";

export const metadata: Metadata = {
  title: "UFC Fight Simulator — AI Matchup Predictor | FightPicks",
  description: "Simulate hypothetical UFC fights across any weight class using our machine learning prediction models.",
  alternates: {
    canonical: "/simulator",
  },
  openGraph: {
    title: "UFC Fight Simulator | FightPicks",
    description: "Simulate hypothetical UFC fights and get AI win probability predictions.",
    url: "https://fightpicks.net/simulator",
  },
};

export default function SimulatorLayout({ children }: { children: React.ReactNode }) {
  return <>{children}</>;
}
