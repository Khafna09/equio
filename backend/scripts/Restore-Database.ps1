# Restores only into an empty, explicitly named database. Never uses --clean.
param(
    [Parameter(Mandatory)] [string] $BackupFile,
    [Parameter(Mandatory)] [string] $ConfirmTargetDatabase,
    [switch] $AllowLocal
)
. (Join-Path $PSScriptRoot 'PostgresMaintenance.ps1')
Initialize-Maintenance $AllowLocal.IsPresent
if ($ConfirmTargetDatabase -cne $env:PGDATABASE) { throw 'Confirmation must exactly match PGDATABASE' }
if ((Invoke-PgScalar "select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace where n.nspname not in ('pg_catalog', 'information_schema') and n.nspname not like 'pg_toast%' and c.relkind in ('r', 'p', 'v', 'm', 'S', 'f')") -ne '0') {
    throw 'Restore target is not empty. Use a new isolated database, not production.'
}
$backup = (Resolve-Path -LiteralPath $BackupFile).Path
$expected = [IO.File]::ReadAllText($backup + '.sha256').Trim()
if ($expected -notmatch '^[a-fA-F0-9]{64}$' -or
        (Get-FileHash -LiteralPath $backup -Algorithm SHA256).Hash -ine $expected) {
    throw 'Backup checksum mismatch'
}
$restoreTool = Get-PgTool 'pg_restore'
$temp = New-MaintenanceTemp 'equio-restore-'
$plain = Join-Path $temp 'database.dump'
try {
    $env:BACKUP_PASSPHRASE | & $script:Gpg --batch --pinentry-mode loopback --passphrase-fd 0 `
        --output $plain --decrypt $backup
    Assert-NativeSuccess 'Backup decryption'
    & $restoreTool --exit-on-error --single-transaction --no-owner --no-privileges --no-password `
        --dbname $env:PGDATABASE $plain
    Assert-NativeSuccess 'Transactional database restore'
    $protected = Invoke-PgScalar "select count(*) from pg_class c join pg_namespace n on n.oid=c.relnamespace where n.nspname='public' and c.relname in ('categories','movements','budgets','saving_goals','savings_pools','savings_pool_transactions') and c.relrowsecurity and c.relforcerowsecurity"
    $version = Invoke-PgScalar 'select version from flyway_schema_history where success order by installed_rank desc limit 1'
    if ($protected -ne '6' -or [int]$version -lt 14) { throw 'Restored schema/RLS verification failed' }
    $mailRls = Invoke-PgScalar @'
select count(*) from (
    values ('email_expense_drafts', 'V18__create_email_expense_drafts.sql', 'V20__create_email_expense_drafts.sql'),
           ('postal_email_deliveries', 'V19__create_postal_delivery_queue.sql', 'V21__create_postal_delivery_queue.sql')
) as mail(tab, legacy, integrated)
where exists (select 1 from public.flyway_schema_history h where h.success and h.script in (mail.legacy, mail.integrated))
  and not exists (
    select 1 from pg_class c join pg_namespace n on n.oid = c.relnamespace
    where n.nspname = 'public' and c.relname = mail.tab and c.relrowsecurity and c.relforcerowsecurity
  )
'@
    if ($mailRls -ne '0') { throw 'Restored email intake tables are missing forced RLS' }
    $radarRls = Invoke-PgScalar @'
select count(*) from (
    values ('radar_preferences'),
           ('radar_pattern_states'),
           ('radar_pattern_exclusions'),
           ('radar_semantic_decisions'),
           ('radar_evaluations'),
           ('radar_notifications'),
           ('radar_notification_items'),
           ('radar_user_quota')
) as radar(tab)
where exists (
    select 1 from public.flyway_schema_history h
    where h.success and h.script = 'V22__create_spending_radar.sql'
)
  and not exists (
    select 1 from pg_class c join pg_namespace n on n.oid = c.relnamespace
    where n.nspname = 'public' and c.relname = radar.tab
      and c.relrowsecurity and c.relforcerowsecurity
      and exists (select 1 from pg_policies p where p.schemaname = 'public' and p.tablename = c.relname)
  )
'@
    if ($radarRls -ne '0') { throw 'Restored spending radar tables are missing forced RLS or policies' }
    Write-Output "Restore complete: schema V$version, required tables with forced RLS. Reapply runtime grants and run security checks before switching traffic."
} finally {
    Remove-MaintenanceTemp $temp $plain
}
