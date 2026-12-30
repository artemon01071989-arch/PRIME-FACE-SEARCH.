create schema if not exists face_index;
revoke all on schema face_index from public, anon, authenticated;
grant usage on schema face_index to service_role;

create table if not exists face_index.sources (
  id bigint generated always as identity primary key,
  canonical_url text not null unique,
  domain text not null,
  source_type text not null default 'public_page',
  status text not null default 'queued' check (status in ('queued','fetching','indexed','blocked','failed','skipped')),
  discovered_at timestamptz not null default now(),
  last_crawled_at timestamptz,
  next_crawl_at timestamptz,
  http_status integer,
  failure_reason text,
  robots_allowed boolean,
  created_at timestamptz not null default now()
);

create table if not exists face_index.images (
  id bigint generated always as identity primary key,
  source_id bigint not null references face_index.sources(id) on delete cascade,
  image_url text not null,
  image_sha256 text,
  content_type text,
  width integer,
  height integer,
  discovered_at timestamptz not null default now(),
  scanned_at timestamptz,
  scan_status text not null default 'queued' check (scan_status in ('queued','scanned','no_face','blocked','failed','skipped'))
);

create table if not exists face_index.crawl_jobs (
  id bigint generated always as identity primary key,
  target_url text not null,
  job_type text not null default 'page' check (job_type in ('page','sitemap','image')),
  status text not null default 'queued' check (status in ('queued','running','done','blocked','failed')),
  attempts integer not null default 0,
  available_at timestamptz not null default now(),
  locked_at timestamptz,
  last_error text,
  created_at timestamptz not null default now(),
  unique(target_url,job_type)
);

create table if not exists face_index.api_usage (
  user_id uuid not null,
  action text not null,
  window_started_at timestamptz not null,
  request_count integer not null default 0,
  primary key(user_id,action,window_started_at)
);

create index if not exists face_sources_queue_idx on face_index.sources(status,next_crawl_at);
create index if not exists face_images_queue_idx on face_index.images(scan_status,discovered_at desc);
create unique index if not exists face_images_source_url_uidx on face_index.images(source_id,image_url);

alter table face_index.sources enable row level security;
alter table face_index.images enable row level security;
alter table face_index.crawl_jobs enable row level security;
alter table face_index.api_usage enable row level security;
revoke all on all tables in schema face_index from public,anon,authenticated;
grant all on all tables in schema face_index to service_role;
grant usage,select on all sequences in schema face_index to service_role;

create or replace function public.upsert_public_face_source(p_url text)
returns bigint language plpgsql set search_path = ''
as $function$
declare v_url text := btrim(p_url); v_host text; v_id bigint;
begin
  if length(v_url)>2048 or v_url !~* '^https://' then raise exception 'Only HTTPS public page URLs are accepted'; end if;
  v_host := lower(split_part(split_part(split_part(v_url,'://',2),'/',1),':',1));
  if v_host='' or v_host='localhost' or v_host ~ '^(127\\.|10\\.|192\\.168\\.|169\\.254\\.|0\\.)' then raise exception 'Private or local hosts are not accepted'; end if;
  insert into face_index.sources(canonical_url,domain) values(v_url,v_host)
  on conflict(canonical_url) do update set canonical_url=excluded.canonical_url
  returning id into v_id;
  return v_id;
end;
$function$;

create or replace function public.upsert_public_face_image(
  p_source_id bigint,p_image_url text,p_image_sha256 text default null,
  p_content_type text default null,p_width integer default null,p_height integer default null
) returns bigint language plpgsql set search_path = ''
as $function$
declare v_id bigint;
begin
  if p_image_url !~* '^https://' or length(p_image_url)>2048 then raise exception 'Only HTTPS image URLs are accepted'; end if;
  insert into face_index.images(source_id,image_url,image_sha256,content_type,width,height)
  values(p_source_id,p_image_url,p_image_sha256,p_content_type,p_width,p_height)
  on conflict(source_id,image_url) do update set
    image_sha256=coalesce(excluded.image_sha256,face_index.images.image_sha256),
    content_type=coalesce(excluded.content_type,face_index.images.content_type),
    width=coalesce(excluded.width,face_index.images.width),
    height=coalesce(excluded.height,face_index.images.height)
  returning id into v_id;
  return v_id;
end;
$function$;

create or replace function public.list_public_face_images(p_limit integer default 50)
returns table(image_id bigint,image_url text,source_page_url text,scan_status text)
language sql stable set search_path = ''
as $function$
  select i.id,i.image_url,s.canonical_url,i.scan_status
  from face_index.images i join face_index.sources s on s.id=i.source_id
  where i.scan_status='queued'
  order by i.discovered_at desc limit greatest(1,least(p_limit,100));
$function$;

create or replace function public.consume_face_index_quota(p_user_id uuid,p_action text,p_limit integer default 30)
returns boolean language plpgsql set search_path = ''
as $function$
declare v_window timestamptz:=date_trunc('minute',now()); v_count integer;
begin
  insert into face_index.api_usage(user_id,action,window_started_at,request_count)
  values(p_user_id,p_action,v_window,1)
  on conflict(user_id,action,window_started_at)
  do update set request_count=face_index.api_usage.request_count+1
  returning request_count into v_count;
  return v_count<=greatest(1,least(p_limit,60));
end;
$function$;

create or replace function public.get_public_face_index_stats()
returns table(source_count bigint,image_count bigint,scanned_image_count bigint,face_vector_count bigint,queued_page_count bigint)
language sql stable set search_path = ''
as $function$
  select
    (select count(*) from face_index.sources),
    (select count(*) from face_index.images),
    (select count(*) from face_index.images where scan_status in ('scanned','no_face')),
    0::bigint,
    (select count(*) from face_index.crawl_jobs where status='queued');
$function$;

revoke all on function public.upsert_public_face_source(text) from public,anon,authenticated;
revoke all on function public.upsert_public_face_image(bigint,text,text,text,integer,integer) from public,anon,authenticated;
revoke all on function public.list_public_face_images(integer) from public,anon,authenticated;
revoke all on function public.consume_face_index_quota(uuid,text,integer) from public,anon,authenticated;
revoke all on function public.get_public_face_index_stats() from public,anon,authenticated;
grant execute on function public.upsert_public_face_source(text) to service_role;
grant execute on function public.upsert_public_face_image(bigint,text,text,text,integer,integer) to service_role;
grant execute on function public.list_public_face_images(integer) to service_role;
grant execute on function public.consume_face_index_quota(uuid,text,integer) to service_role;
grant execute on function public.get_public_face_index_stats() to service_role;
