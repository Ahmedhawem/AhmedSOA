---
name: PawCare
colors:
  surface: '#f9f9ff'
  surface-dim: '#cbdbf9'
  surface-bright: '#f9f9ff'
  surface-container-lowest: '#ffffff'
  surface-container-low: '#f0f3ff'
  surface-container: '#e7eeff'
  surface-container-high: '#dee8ff'
  surface-container-highest: '#d5e3ff'
  on-surface: '#0c1c32'
  on-surface-variant: '#3e494a'
  inverse-surface: '#223148'
  inverse-on-surface: '#ebf1ff'
  outline: '#6e797b'
  outline-variant: '#bdc9ca'
  surface-tint: '#006874'
  primary: '#00646f'
  on-primary: '#ffffff'
  primary-container: '#087f8c'
  on-primary-container: '#effdff'
  inverse-primary: '#79d4e2'
  secondary: '#ae2f34'
  on-secondary: '#ffffff'
  secondary-container: '#ff6b6b'
  on-secondary-container: '#6d0010'
  tertiary: '#765500'
  on-tertiary: '#ffffff'
  tertiary-container: '#956c00'
  on-tertiary-container: '#fff9f5'
  error: '#ba1a1a'
  on-error: '#ffffff'
  error-container: '#ffdad6'
  on-error-container: '#93000a'
  primary-fixed: '#95f1ff'
  primary-fixed-dim: '#79d4e2'
  on-primary-fixed: '#001f24'
  on-primary-fixed-variant: '#004f57'
  secondary-fixed: '#ffdad8'
  secondary-fixed-dim: '#ffb3b0'
  on-secondary-fixed: '#410006'
  on-secondary-fixed-variant: '#8c1520'
  tertiary-fixed: '#ffdea4'
  tertiary-fixed-dim: '#f4be4e'
  on-tertiary-fixed: '#261900'
  on-tertiary-fixed-variant: '#5d4200'
  background: '#f9f9ff'
  on-background: '#0c1c32'
  surface-variant: '#d5e3ff'
typography:
  display-lg:
    fontFamily: Plus Jakarta Sans
    fontSize: 48px
    fontWeight: '700'
    lineHeight: 56px
    letterSpacing: -0.02em
  display-lg-mobile:
    fontFamily: Plus Jakarta Sans
    fontSize: 32px
    fontWeight: '700'
    lineHeight: 40px
    letterSpacing: -0.02em
  headline-lg:
    fontFamily: Plus Jakarta Sans
    fontSize: 32px
    fontWeight: '700'
    lineHeight: 40px
    letterSpacing: -0.01em
  headline-md:
    fontFamily: Plus Jakarta Sans
    fontSize: 24px
    fontWeight: '600'
    lineHeight: 32px
  headline-sm:
    fontFamily: Plus Jakarta Sans
    fontSize: 20px
    fontWeight: '600'
    lineHeight: 28px
  title-lg:
    fontFamily: Plus Jakarta Sans
    fontSize: 18px
    fontWeight: '600'
    lineHeight: 24px
  body-lg:
    fontFamily: Manrope
    fontSize: 16px
    fontWeight: '400'
    lineHeight: 24px
  body-md:
    fontFamily: Manrope
    fontSize: 14px
    fontWeight: '400'
    lineHeight: 20px
  body-sm:
    fontFamily: Manrope
    fontSize: 12px
    fontWeight: '400'
    lineHeight: 18px
  label-lg:
    fontFamily: Manrope
    fontSize: 14px
    fontWeight: '600'
    lineHeight: 20px
    letterSpacing: 0.01em
  label-md:
    fontFamily: Manrope
    fontSize: 12px
    fontWeight: '600'
    lineHeight: 16px
    letterSpacing: 0.02em
  label-sm:
    fontFamily: Manrope
    fontSize: 11px
    fontWeight: '600'
    lineHeight: 14px
    letterSpacing: 0.03em
rounded:
  sm: 0.5rem
  DEFAULT: 1rem
  md: 1.5rem
  lg: 2rem
  xl: 3rem
  full: 9999px
spacing:
  gutter: 1.5rem
  margin: 1.5rem
  space-xs: 0.25rem
  space-sm: 0.5rem
  space-md: 1rem
  space-lg: 1.5rem
  space-xl: 2.5rem
---

## Brand & Style

This design system powers PawCare, a digital veterinary and pet-care platform built for pet parents who want clinical trustworthiness without cold, sterile interfaces. The experience balances warmth, optimism, and clarity—making appointment booking, telehealth consultations, and health record tracking feel calm and reassuring.

The visual language follows a **Premium Soft & Friendly** approach with a **Corporate / Modern** structural foundation. Generous whitespace, pill-shaped surfaces, and vibrant, harmonious color accents replace generic minimalist SaaS templates with a tactile, approachable aesthetic.

## Colors

The palette pairs a vibrant, trustworthy teal with warm, expressive accents on a soft cream canvas.

- **Primary (`#087F8C`):** Vibrant Teal drives primary actions, active navigation states, and key brand moments.
- **Secondary (`#FF6B6B`):** Coral highlights urgent alerts, vaccination reminders, and high-priority notifications.
- **Tertiary (`#FFC857`):** Sunny Yellow draws friendly attention to badges, featured care tips, and onboarding cues.
- **Neutral (`#202F46`):** Midnight Navy provides crisp, high-contrast legibility for headings and body copy.
- **Extended Semantic & Surface Roles:**
  - **Fresh Mint (`#35BFA3`):** Success states, completed appointments, and healthy status indicators.
  - **Soft Purple (`#8B72E8`):** Secondary categories, telehealth tags, and wellness-plan accents.
  - **Warm Cream (`#FFF8F0`):** Default page background and soft, welcoming surface containers.
  - **Pure White (`#FFFFFF`):** Elevated cards, modals, and interactive surfaces.

All text and interactive elements must maintain WCAG AA contrast (at least 4.5:1 for body text and 3:1 for large text and UI controls).

## Typography

This design system pairs **Plus Jakarta Sans** for headings and display text with **Manrope** for body copy and UI controls. Plus Jakarta Sans brings a soft, rounded, and welcoming character to headlines, while Manrope delivers calm, balanced legibility for medical notes, dosages, and form controls.

- **Responsive Scaling:** Use `display-lg-mobile` (32px) on viewports below `768px` to prevent oversized headlines from crowding mobile screens.
- **Hierarchy:** Headings use `600`–`700` weights in Midnight Navy (`#202F46`). Body copy stays at `400` weight with generous line heights (`1.5x`) for effortless scanning.

## Layout & Spacing

The layout uses a **12-column fluid grid** on desktop and tablet, collapsing to a **4-column fluid grid** on mobile. Content stretches cleanly within a maximum container width of `1280px`, centered on the Warm Cream (`#FFF8F0`) canvas.

- **Breakpoints:**
  - **Mobile (`< 640px`):** 4 columns, `1rem` (`16px`) outer margins, `1rem` (`16px`) gutters. Stack cards vertically.
  - **Tablet (`640px – 1023px`):** 8 columns, `1.5rem` (`24px`) outer margins, `1.5rem` (`24px`) gutters. Use 2-column card grids.
  - **Desktop (`>= 1024px`):** 12 columns, `2rem` (`32px`) outer margins, `1.5rem` (`24px`) gutters. Support 3-column dashboard grids and persistent side navigation.
- **Rhythm:** Use `space-md` (`1rem`) for internal card padding on compact elements and `space-lg` (`1.5rem`) to `space-xl` (`2.5rem`) for section separation.

## Elevation & Depth

Hierarchy is established through **tonal layers** and **ambient shadows** rather than heavy borders:

- **Surface Contrast:** Pure White (`#FFFFFF`) cards sit directly on the Warm Cream (`#FFF8F0`) background, creating immediate visual separation without harsh outlines.
- **Ambient Shadows:** Elevated cards, floating action buttons, and dropdowns use extra-diffused, low-opacity shadows tinted with Midnight Navy (`rgba(32, 47, 70, 0.06)` to `0.10`), with a `16px`–`24px` blur radius and `4px`–`8px` vertical offset.
- **Interactive Lift:** Hovering over clickable cards or primary buttons subtly increases shadow diffusion and shifts the element `2px` upward.

## Shapes

This design system uses a **Pill-shaped (`3`)** roundedness scale to reinforce a friendly, approachable, and safe feel across all touchpoints.

- **Base (`1rem` / `16px`):** Standard containers, input fields, and medium buttons.
- **Large (`2rem` / `32px`):** Feature cards, appointment summaries, and modal sheets.
- **Pill (`9999px`):** Primary CTAs, status badges, filter chips, and avatar frames.

## Components

- **Buttons:** Primary buttons use Vibrant Teal (`#087F8C`) with Pure White (`#FFFFFF`) text, pill-shaped corners, and `space-md` horizontal padding. Secondary buttons use a soft teal tint (`rgba(8, 127, 140, 0.1)`) with `#087F8C` text. Destructive or urgent actions use Coral (`#FF6B6B`).
- **Chips & Badges:** Pill-shaped (`9999px`) with `label-md` typography. Use Fresh Mint (`#35BFA3`) for "Healthy" or "Confirmed", Sunny Yellow (`#FFC857`) for "Upcoming", Coral (`#FF6B6B`) for "Due Soon", and Soft Purple (`#8B72E8`) for "Telehealth".
- **Cards:** Pure White (`#FFFFFF`) surface, `1.5rem` (`24px`) corner radius, `space-lg` internal padding, and ambient navy-tinted shadow.
- **Input Fields:** `1rem` (`16px`) corner radius, Pure White (`#FFFFFF`) background, subtle `1px` border (`rgba(32, 47, 70, 0.15)`), and a `2px` Vibrant Teal (`#087F8C`) focus ring.
- **Checkboxes & Radio Buttons:** Generously sized (`20px`) with rounded corners (`6px` for checkboxes, full circle for radios) and Vibrant Teal (`#087F8C`) active fills.
- **Lists:** Clean vertical stacks with `space-sm` (`8px`) gaps, optional leading pet avatars, and subtle dividers (`rgba(32, 47, 70, 0.08)`).
- **Pet Profile Switcher:** A horizontal pill-bar at the top of dashboards allowing pet parents to toggle between pets using circular avatars and active teal rings.