import { ArrowUp as LucideArrowUp, RotateCcw as LucideRotateCcw } from 'lucide-react';
import { Menu as LucideMenu, ChevronDown as LucideChevronDown } from 'lucide-react';
import { forwardRef, useContext } from 'react';
import { IconSizeContext } from './IconSizeContext';
import { BrainCircuit as LucideBrainCircuit, ChefHat as LucideChefHat, Clapperboard as LucideClapperboard, GraduationCap as LucideGraduationCap, House as LucideHouse, LogOut as LucideLogOut, Rocket as LucideRocket } from 'lucide-react';
import { Eye as LucideEye, EyeOff as LucideEyeOff } from 'lucide-react';
import { Brain as LucideBrain } from 'lucide-react';
import { ArrowRight as LucideArrowRight, ArrowUpRight as LucideArrowUpRight, BadgeCheck as LucideBadgeCheck, BookOpen as LucideBookOpen, Check as LucideCheck, ChevronLeft as LucideChevronLeft, ChevronRight as LucideChevronRight, CircleHelp as LucideCircleHelp, Database as LucideDatabase, Download as LucideDownload, FileCheck2 as LucideFileCheck2, FileText as LucideFileText, Folder as LucideFolder, FolderOpen as LucideFolderOpen, Layers3 as LucideLayers3, LayoutDashboard as LucideLayoutDashboard, LockKeyhole as LucideLockKeyhole, Mail as LucideMail, MessageSquare as LucideMessageSquare, Pencil as LucidePencil, Plus as LucidePlus, RefreshCw as LucideRefreshCw, Search as LucideSearch, Send as LucideSend, Settings as LucideSettings, ShieldCheck as LucideShieldCheck, Sparkles as LucideSparkles, ThumbsDown as LucideThumbsDown, ThumbsUp as LucideThumbsUp, Trash2 as LucideTrash2, Upload as LucideUpload, UserRound as LucideUserRound, X as LucideX, type LucideIcon, type LucideProps } from 'lucide-react';

/** One icon family, optical size scale and stroke weight across the workspace. */
function workspaceIcon(Icon: LucideIcon, name: string) {
  const Component = forwardRef<SVGSVGElement, LucideProps>(function WorkspaceIcon(
    { size = 20, strokeWidth = 1.75, className = '', ...props }, ref,
  ) {
    const controlSize = useContext(IconSizeContext);
    const opticalSize = controlSize ?? (typeof size === 'number' ? (size <= 16 ? 16 : size <= 24 ? 20 : size <= 32 ? 28 : 48) : size);
    return <Icon {...props} ref={ref} size={opticalSize} strokeWidth={strokeWidth} absoluteStrokeWidth
      className={['ui-icon', className].filter(Boolean).join(' ')} focusable="false"
      aria-hidden={props['aria-hidden'] ?? (props['aria-label'] ? undefined : true)}/>;
  });
  Component.displayName = `Ui${name}`;
  return Component;
}

export const ArrowRight = workspaceIcon(LucideArrowRight, 'ArrowRight');
export const ArrowUpRight = workspaceIcon(LucideArrowUpRight, 'ArrowUpRight');
export const BadgeCheck = workspaceIcon(LucideBadgeCheck, 'BadgeCheck');
export const BookOpen = workspaceIcon(LucideBookOpen, 'BookOpen');
export const Check = workspaceIcon(LucideCheck, 'Check');
export const ChevronLeft = workspaceIcon(LucideChevronLeft, 'ChevronLeft');
export const ChevronRight = workspaceIcon(LucideChevronRight, 'ChevronRight');
export const CircleHelp = workspaceIcon(LucideCircleHelp, 'CircleHelp');
export const Database = workspaceIcon(LucideDatabase, 'Database');
export const Download = workspaceIcon(LucideDownload, 'Download');
export const FileCheck2 = workspaceIcon(LucideFileCheck2, 'FileCheck2');
export const FileText = workspaceIcon(LucideFileText, 'FileText');
export const Folder = workspaceIcon(LucideFolder, 'Folder');
export const FolderOpen = workspaceIcon(LucideFolderOpen, 'FolderOpen');
export const Layers3 = workspaceIcon(LucideLayers3, 'Layers3');
export const LayoutDashboard = workspaceIcon(LucideLayoutDashboard, 'LayoutDashboard');
export const LockKeyhole = workspaceIcon(LucideLockKeyhole, 'LockKeyhole');
export const Mail = workspaceIcon(LucideMail, 'Mail');
export const MessageSquare = workspaceIcon(LucideMessageSquare, 'MessageSquare');
export const Pencil = workspaceIcon(LucidePencil, 'Pencil');
export const Plus = workspaceIcon(LucidePlus, 'Plus');
export const RefreshCw = workspaceIcon(LucideRefreshCw, 'RefreshCw');
export const Search = workspaceIcon(LucideSearch, 'Search');
export const Send = workspaceIcon(LucideSend, 'Send');
export const Settings = workspaceIcon(LucideSettings, 'Settings');
export const ShieldCheck = workspaceIcon(LucideShieldCheck, 'ShieldCheck');
export const Sparkles = workspaceIcon(LucideSparkles, 'Sparkles');
export const ThumbsDown = workspaceIcon(LucideThumbsDown, 'ThumbsDown');
export const ThumbsUp = workspaceIcon(LucideThumbsUp, 'ThumbsUp');
export const Trash2 = workspaceIcon(LucideTrash2, 'Trash2');
export const Upload = workspaceIcon(LucideUpload, 'Upload');
export const UserRound = workspaceIcon(LucideUserRound, 'UserRound');
export const X = workspaceIcon(LucideX, 'X');
export const BrainCircuit = workspaceIcon(LucideBrainCircuit, 'BrainCircuit');
export const ChefHat = workspaceIcon(LucideChefHat, 'ChefHat');
export const Clapperboard = workspaceIcon(LucideClapperboard, 'Clapperboard');
export const GraduationCap = workspaceIcon(LucideGraduationCap, 'GraduationCap');
export const House = workspaceIcon(LucideHouse, 'House');
export const LogOut = workspaceIcon(LucideLogOut, 'LogOut');
export const Rocket = workspaceIcon(LucideRocket, 'Rocket');
export const Eye = workspaceIcon(LucideEye, 'Eye');
export const EyeOff = workspaceIcon(LucideEyeOff, 'EyeOff');
export const Brain = workspaceIcon(LucideBrain, 'Brain');

export const Menu = workspaceIcon(LucideMenu, 'Menu');
export const ChevronDown = workspaceIcon(LucideChevronDown, 'ChevronDown');

export const ArrowUp = workspaceIcon(LucideArrowUp, 'ArrowUp');
export const RotateCcw = workspaceIcon(LucideRotateCcw, 'RotateCcw');
