import { createContext } from 'react';

/** Buttons establish a common optical icon size without adding DOM wrappers. */
export const IconSizeContext = createContext<number | null>(null);
