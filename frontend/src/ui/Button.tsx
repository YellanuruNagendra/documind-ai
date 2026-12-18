import { forwardRef, type ButtonHTMLAttributes } from 'react';
import { Link, type LinkProps } from 'react-router-dom';
import { IconSizeContext } from './IconSizeContext';

export type ButtonVariant = 'primary' | 'secondary' | 'danger' | 'ghost' | 'navigation' | 'tile';
export type ButtonSize = 'sm' | 'md' | 'lg' | 'icon';
interface Appearance { variant?: ButtonVariant; size?: ButtonSize; className?: string }
const legacyClass: Record<ButtonVariant, string> = {
  primary: 'primary', secondary: 'secondary', danger: 'danger', ghost: 'text-button', navigation: '', tile: '',
};
function classes(variant: ButtonVariant, className: string) {
  return ['ui-button', legacyClass[variant], className].filter(Boolean).join(' ');
}

export interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement>, Appearance { loading?: boolean }

/** Native attributes and form-submit behavior are forwarded without event interception. */
export const Button = forwardRef<HTMLButtonElement, ButtonProps>(function Button(
  { variant = 'secondary', size = 'md', className = '', loading = false, children, ...props }, ref,
) {
  return <button {...props} ref={ref} className={classes(variant, className)} data-variant={variant} data-size={size}
    data-loading={loading || undefined} aria-busy={props['aria-busy'] ?? (loading || undefined)}>
    <IconSizeContext.Provider value={variant === 'tile' ? null : variant === 'navigation' ? 20 : size === 'icon' ? 18 : size === 'lg' ? 20 : 16}>
      {loading && <span className="ui-button-spinner" aria-hidden="true"/>}{children}
    </IconSizeContext.Provider>
  </button>;
});

export const LinkButton = forwardRef<HTMLAnchorElement, LinkProps & Appearance>(function LinkButton(
  { variant = 'secondary', size = 'md', className = '', children, ...props }, ref,
) {
  return <Link {...props} ref={ref} className={classes(variant, className)} data-variant={variant} data-size={size}>
    <IconSizeContext.Provider value={variant === 'tile' ? null : variant === 'navigation' ? 20 : size === 'icon' ? 18 : size === 'lg' ? 20 : 16}>{children}</IconSizeContext.Provider>
  </Link>;
});
