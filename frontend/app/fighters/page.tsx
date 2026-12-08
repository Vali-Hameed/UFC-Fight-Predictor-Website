export const revalidate = 3600;

import { fetchFighterDirectory } from "@/lib/api";
import { FightersDirectoryClient } from "./fighters-directory-client";

export default async function FightersDirectoryPage() {
  const initialData = await fetchFighterDirectory({ page: 0, size: 24 }, 3600).catch(() => null);
  return <FightersDirectoryClient initialData={initialData} />;
}
