import { useRef, useState } from 'react';
import { Bell } from 'lucide-react';
import { useI18n } from '../../i18n/i18nContextValue';
import { useRadarNotifications } from '../../hooks/useSpendingRadar';
import { isSpendingRadarEnabled } from './radarFlag';
import { formatUnreadAriaBadge } from './radarFormatters';
import { RadarNotificationDrawer } from './RadarNotificationDrawer';

export function RadarNotificationBell() {
  const { t } = useI18n();
  const [isOpen, setIsOpen] = useState(false);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const enabled = isSpendingRadarEnabled();
  const notifications = useRadarNotifications(enabled);

  if (!enabled || notifications.isUnavailable) {
    return null;
  }

  const unreadCount = notifications.unreadCount;
  const ariaLabel = unreadCount > 0
    ? t('radar.bell.ariaWithUnread', { count: unreadCount })
    : t('radar.bell.ariaNoUnread');

  const handleClose = () => {
    setIsOpen(false);
    window.setTimeout(() => {
      triggerRef.current?.focus();
    }, 0);
  };

  return (
    <>
      <button
        ref={triggerRef}
        type="button"
        onClick={() => setIsOpen(true)}
        aria-label={ariaLabel}
        aria-expanded={isOpen}
        aria-haspopup="dialog"
        className="relative inline-flex items-center justify-center rounded-xl p-2 text-neutral-600 dark:text-neutral-300 hover:bg-neutral-200/70 dark:hover:bg-neutral-800 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500"
      >
        <Bell className="w-5 h-5" aria-hidden="true" />
        {unreadCount > 0 && (
          <span
            aria-hidden="true"
            className="absolute -top-0.5 -right-0.5 min-w-[18px] h-[18px] px-1 rounded-full bg-primary-600 text-white text-[10px] font-bold flex items-center justify-center leading-none shadow-xs"
          >
            {formatUnreadAriaBadge(unreadCount)}
          </span>
        )}
      </button>

      {unreadCount > 0 && !isOpen && (
        <span className="sr-only" role="status" aria-live="polite">
          {t('radar.bell.newNoticeAnnouncement', { count: unreadCount })}
        </span>
      )}

      <RadarNotificationDrawer
        isOpen={isOpen}
        onClose={handleClose}
        items={notifications.items}
        unreadCount={unreadCount}
        hasNextPage={notifications.hasNextPage}
        isLoading={notifications.isLoading}
        isFetchingNextPage={notifications.isFetchingNextPage}
        error={notifications.error}
        onFetchNextPage={() => void notifications.fetchNextPage()}
        onRetryList={() => void notifications.refetch()}
      />
    </>
  );
}
