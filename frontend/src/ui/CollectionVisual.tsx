import { ChefHat, Clapperboard, Folder, GraduationCap } from './icons';

/** Cover choices are decorative, based on the collection name, never document metadata. */
export default function CollectionVisual({ name }: { name: string }) {
  const value = name.toLowerCase();
  const category = /cook|recipe|kitchen|food/.test(value) ? 'cooking' : /movie|film|video/.test(value) ? 'movies' : /study|research|learn|school|notes/.test(value) ? 'study' : 'general';
  const Icon = category === 'cooking' ? ChefHat : category === 'movies' ? Clapperboard : category === 'study' ? GraduationCap : Folder;
  return <span className="collection-card-art" data-cover={category} aria-hidden="true"><Icon size={48}/><span/><span/></span>;
}
