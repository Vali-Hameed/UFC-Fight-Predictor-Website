"use client";

import { useEffect, useState } from "react";
import { apiFetch, FightDto, FighterQuickDto, MlPredictionDto, CommunityVoteDto, normalizeFighterName } from "@/lib/api";
import { PredictionCard } from "@/components/prediction-card";

type FightCardData = {
  fight: FightDto;
  mlPrediction: MlPredictionDto | null;
  communityVote: CommunityVoteDto | null;
};

type LiveFightsListProps = {
  eventId: string | number;
  initialFights: FightCardData[];
  isEventStarted: boolean;
  isArchived: boolean;
  eventDate?: string | null;
  fighterMetaMap?: Record<string, FighterQuickDto>;
};

function lookupFighterMeta(
  map: Record<string, FighterQuickDto> | undefined,
  name: string | null | undefined
): FighterQuickDto | null {
  if (!map || !name) return null;
  return map[name] ?? map[normalizeFighterName(name)] ?? null;
}

function CollapsibleCanceledFights({ fights, isEventStarted, isArchived }: { fights: FightCardData[], isEventStarted: boolean, isArchived: boolean }) {
  const [isOpen, setIsOpen] = useState(false);

  if (fights.length === 0) return null;

  return (
    <div className="mt-8 rounded-3xl border border-white/10 bg-white/5 p-5 shadow-sm">
      <button 
        onClick={() => setIsOpen(!isOpen)} 
        className="flex items-center justify-between gap-2 text-2xl font-black tracking-tight mb-4 w-full text-left text-white transition-colors hover:text-red-600"
      >
        <span>Canceled Fights</span>
        <svg 
          xmlns="http://www.w3.org/2000/svg" 
          width="24" height="24" 
          viewBox="0 0 24 24" fill="none" stroke="currentColor" 
          strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" 
          className={`transition-transform duration-300 ${isOpen ? 'rotate-180' : ''} text-white/50`}
        >
          <path d="m6 9 6 6 6-6"/>
        </svg>
      </button>
      
      {isOpen && (
        <div className="space-y-4">
          {fights.map(({ fight, mlPrediction, communityVote }) => (
            <PredictionCard 
              key={fight.id} 
              fight={fight} 
              mlPrediction={mlPrediction} 
              communityVote={communityVote} 
              isEventStarted={isEventStarted} 
              isArchived={isArchived} 
            />
          ))}
        </div>
      )}
    </div>
  );
}

export function LiveFightsList({
  eventId,
  initialFights,
  isEventStarted: initialIsEventStarted,
  isArchived: initialIsArchived,
  eventDate,
  fighterMetaMap,
}: LiveFightsListProps) {
  const [fights, setFights] = useState<FightCardData[]>(initialFights);
  const [isArchived, setIsArchived] = useState<boolean>(initialIsArchived);
  const [isEventStarted, setIsEventStarted] = useState<boolean>(
    () => initialIsEventStarted || Boolean(eventDate && new Date(eventDate).getTime() <= Date.now())
  );

  useEffect(() => {
    if (typeof window !== "undefined") {
      const params = new URLSearchParams(window.location.search);
      if (params.get("archived") === "true") {
        setIsArchived(true);
      }
    }
  }, []);

  // Re-evaluate event start time in the browser so ISR-cached pages flip to live automatically at start time
  useEffect(() => {
    if (isEventStarted || isArchived || !eventDate) return;
    const startMs = new Date(eventDate).getTime();
    if (Number.isNaN(startMs)) return;
    const remainingMs = startMs - Date.now();
    if (remainingMs <= 0) {
      setIsEventStarted(true);
      return;
    }
    // Schedule exact flip if event starts within 24 hours
    if (remainingMs <= 24 * 60 * 60 * 1000) {
      const timer = setTimeout(() => setIsEventStarted(true), remainingMs);
      return () => clearTimeout(timer);
    }
  }, [eventDate, isEventStarted, isArchived]);

  const hasIncompleteFights = fights.some(f => f.fight.status !== "COMPLETED" && f.fight.status !== "CANCELED");

  useEffect(() => {
    // Only poll if the event has started, is not archived, and there are fights that are not completed
    if (!isEventStarted || isArchived || !hasIncompleteFights) {
      return;
    }

    let cancelled = false;
    const pollFights = async () => {
      try {
        const updatedFights = await apiFetch<FightDto[]>(`/api/v1/events/${eventId}/fights`);
        if (!cancelled && updatedFights && updatedFights.length > 0) {
          setFights(current =>
            current.map(card => {
              const updatedFight = updatedFights.find(f => f.id === card.fight.id);
              return updatedFight ? { ...card, fight: updatedFight } : card;
            })
          );
        }
      } catch {
        // ignore polling errors
      }
    };

    // Fetch fresh live status immediately on mount so ISR-cached HTML catches up right away
    void pollFights();
    const interval = setInterval(pollFights, 30000); // 30 seconds

    return () => {
      cancelled = true;
      clearInterval(interval);
    };
  }, [eventId, isEventStarted, isArchived, hasIncompleteFights]);

  const activeFights = fights.filter(f => f.fight.status !== "CANCELED");
  const canceledFights = fights.filter(f => f.fight.status === "CANCELED");

  return (
    <div className="space-y-4">
      {activeFights.map(({ fight, mlPrediction, communityVote }) => (
        <PredictionCard 
          key={fight.id} 
          fight={fight} 
          mlPrediction={mlPrediction} 
          communityVote={communityVote} 
          isEventStarted={isEventStarted} 
          isArchived={isArchived}
          fighter1Meta={lookupFighterMeta(fighterMetaMap, fight.fighter1Name)}
          fighter2Meta={lookupFighterMeta(fighterMetaMap, fight.fighter2Name)}
        />
      ))}
      <CollapsibleCanceledFights 
        fights={canceledFights} 
        isEventStarted={isEventStarted} 
        isArchived={isArchived} 
      />
    </div>
  );
}
