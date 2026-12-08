export const revalidate = 300;
import type { Metadata } from "next";

export const metadata: Metadata = {
  title: "Global Leaderboard & Scoring Rules | FightPicks",
  description: "View the global and seasonal rankings of the top UFC fight predictors on FightPicks. Track prediction accuracy, total points, win streaks, and scoring rules.",
  alternates: {
    canonical: "/leaderboard",
  },
  openGraph: {
    title: "Global Leaderboard | FightPicks",
    description: "View the global rankings of the best UFC fight predictors and scoring rules.",
    url: "https://fightpicks.net/leaderboard",
  },
};
import { SectionCard } from "@/components/section-card";
import { apiFetch, LeaderboardDto, LeaderboardFiltersDto } from "@/lib/api";
import { LeaderboardView } from "@/components/leaderboard-view";

export default async function LeaderboardPage() {
  const [leaderboard, filters] = await Promise.all([
    apiFetch<LeaderboardDto[]>("/api/v1/leaderboard", { next: { revalidate: 300 } }).catch(() => []),
    apiFetch<LeaderboardFiltersDto>("/api/v1/leaderboard/filters", { next: { revalidate: 300 } }).catch(() => null),
  ]);

  const faqJsonLd = {
    "@context": "https://schema.org",
    "@type": "FAQPage",
    mainEntity: [
      {
        "@type": "Question",
        name: "How does UFC prediction scoring work on FightPicks?",
        acceptedAnswer: {
          "@type": "Answer",
          text: "Correctly predicting the fight winner awards 10 base points. Correctly calling the finish method adds +4 points, predicting the exact round adds +7 points, and nailing all three (Winner, Method, and Round) earns a +10 Perfect Pick bonus for 31 total points.",
        },
      },
      {
        "@type": "Question",
        name: "How are FightPicks leaderboards tracked?",
        acceptedAnswer: {
          "@type": "Answer",
          text: "FightPicks tracks All-Time career leaderboards, annual Season leaderboards, and individual Event leaderboards based on total points, accuracy, and win streaks.",
        },
      },
    ],
  };

  return (
    <div className="mx-auto max-w-7xl px-4 py-10 sm:px-6 lg:px-8">
      <script
        type="application/ld+json"
        dangerouslySetInnerHTML={{ __html: JSON.stringify(faqJsonLd) }}
      />
      <SectionCard eyebrow="Ranks" title="Global leaderboard" description="See who holds the crown. Rankings are based on total prediction points, accuracy, and current win streaks.">
        <LeaderboardView initialLeaderboard={leaderboard} initialFilters={filters} />
      </SectionCard>

      <div className="mt-10">
        <SectionCard eyebrow="Rules" title="How scoring works" description="Points are awarded based on the accuracy of your predictions. But beware, predicting exact rounds or methods carries a high risk!">
          <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
            <div className="rounded-2xl border border-white/10 bg-white/5 p-5">
              <h4 className="text-lg font-semibold text-white">Winner</h4>
              <p className="mt-2 text-sm text-white/70">Correctly predict the winner to earn a base of <strong className="text-gold">10 points</strong>.</p>
            </div>
            <div className="rounded-2xl border border-white/10 bg-white/5 p-5">
              <h4 className="text-lg font-semibold text-white">Method</h4>
              <p className="mt-2 text-sm text-white/70">Correctly predict the winning method for a <strong className="text-gold">+4 point</strong> bonus.</p>
            </div>
            <div className="rounded-2xl border border-white/10 bg-white/5 p-5">
              <h4 className="text-lg font-semibold text-white">Round</h4>
              <p className="mt-2 text-sm text-white/70">Correctly predict the exact round for a <strong className="text-gold">+7 point</strong> bonus.</p>
            </div>
            <div className="rounded-2xl border border-gold/30 bg-gold/5 p-5">
              <h4 className="text-lg font-semibold text-gold">Perfect Pick</h4>
              <p className="mt-2 text-sm text-white/70">Nail the winner, method, and round perfectly to earn a <strong className="text-gold">+10 point</strong> bonus (Total: <strong className="text-gold">31 points</strong>).</p>
            </div>
            <div className="rounded-2xl border border-white/10 bg-white/5 p-5">
              <h4 className="text-lg font-semibold text-white">Draw / No Contest</h4>
              <p className="mt-2 text-sm text-white/70">Correctly predicting a rare Draw or No Contest yields a massive <strong className="text-gold">20 points</strong>.</p>
            </div>
            <div className="rounded-2xl border border-red-500/30 bg-red-500/5 p-5">
              <h4 className="text-lg font-semibold text-red-400">High Risk, High Reward</h4>
              <p className="mt-2 text-sm text-white/70">If you predict the method or round, you <strong className="text-white">must</strong> get them right. If your winner is correct but your method or round guess is wrong, you get <strong className="text-red-400">0 points</strong>!</p>
            </div>
          </div>
        </SectionCard>
      </div>
    </div>
  );
}