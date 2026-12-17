import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Copy, Mail } from 'lucide-react';
import apiClient from '../../api/apiClient';
import { privateQueryKey } from '../../api/queryCache';
import { useAuth } from '../../contexts/authContextValue';
import { useI18n } from '../../i18n/i18nContextValue';

const ns = 'history.emailDrafts.';

export function EmailCaptureSettings() {
  const { t } = useI18n();
  const { user } = useAuth();
  const [sender, setSender] = useState('');
  const [subject, setSubject] = useState('');
  const [notice, setNotice] = useState('');
  const { data, isPending, isError } = useQuery({
    queryKey: privateQueryKey(user?.id, ['email-setup']),
    enabled: Boolean(user),
    queryFn: async ({ signal }) => (await apiClient.get<string[]>('/expense-drafts/setup', { signal })).data,
  });
  const search = /^[\w.+-]+@[\w.-]+\.[a-z]{2,}$/i.test(sender.trim()) && subject.trim()
    ? 'from:' + sender.trim() + ' subject:"' + subject.replace(/["\r\n]/g, '').trim() + '"' : '';

  async function copy(value: string) {
    try {
      await navigator.clipboard.writeText(value);
      setNotice(t(ns + 'copied'));
    } catch {
      setNotice(t(ns + 'copyError'));
    }
  }

  return <section className="space-y-3 border-t border-neutral-200 pt-4 text-sm dark:border-neutral-700">
    <h3 className="flex items-center gap-2 font-medium"><Mail size={18} aria-hidden="true" />{t(ns + 'setup')}</h3>
    {isPending && <p role="status">{t(ns + 'loading')}</p>}
    {isError && <p role="alert">{t(ns + 'error')}</p>}
    {data?.length === 0 && <p>{t(ns + 'noInbox')}</p>}
    {!!data?.length && <>
      {data.map(address => <div key={address} className="flex flex-wrap items-center gap-2">
        <code className="min-w-0 break-all">{address}</code>
        <button className="rounded-md border p-1.5" type="button" title={t(ns + 'copy')}
          aria-label={t(ns + 'copy')} onClick={() => void copy(address)}><Copy size={16} aria-hidden="true" /></button>
      </div>)}
      <p>{t(ns + 'forwarding')}</p>
      <div className="flex flex-wrap gap-3">
        <a className="underline" href="https://support.google.com/mail/answer/10957" target="_blank" rel="noreferrer">{t(ns + 'gmail')}</a>
        <a className="underline" href="https://support.microsoft.com/outlook/mail/use-rules-to-automatically-forward-messages" target="_blank" rel="noreferrer">{t(ns + 'outlook')}</a>
      </div>
      <div className="grid gap-2 sm:grid-cols-2">
        <label className="grid gap-1">{t(ns + 'from')}
          <input type="email" value={sender} maxLength={254} className="w-full rounded-md border bg-transparent p-2"
            onChange={e => setSender(e.target.value)} />
        </label>
        <label className="grid gap-1">{t(ns + 'subject')}
          <input value={subject} maxLength={80} className="w-full rounded-md border bg-transparent p-2"
            onChange={e => setSubject(e.target.value)} />
        </label>
      </div>
      {search && <label className="flex flex-wrap items-center gap-2">{t(ns + 'gmailFilter')}
        <input readOnly className="min-w-0 flex-1 rounded-md border bg-transparent p-2" value={search} />
        <button className="rounded-md border p-1.5" type="button" title={t(ns + 'copy')}
          aria-label={t(ns + 'copy')} onClick={() => void copy(search)}><Copy size={16} aria-hidden="true" /></button>
      </label>}
      <p>{t(ns + 'disconnect')}</p>
    </>}
    {notice && <p role="status">{notice}</p>}
  </section>;
}
