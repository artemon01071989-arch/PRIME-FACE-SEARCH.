-- Keep public image discovery separate from biometric processing.
-- Face embeddings stay on the user's device and are never stored in this shared index.

create or replace function public.upsert_public_face_source(p_url text)
returns bigint
language plpgsql
set search_path = ''
as $function$
declare
  v_url text := btrim(p_url);
  v_host text;
  v_source_id bigint;
begin
  if length(v_url) > 2048 or v_url !~* '^https://' then
    raise exception 'Only HTTPS public page URLs are accepted';
  end if;
  v_host := lower(split_part(split_part(split_part(v_url, '://', 2), '/', 1), ':', 1));
  if v_host = '' or v_host = 'localhost' or v_host ~ '^(127\.|10\.|192\.168\.|169\.254\.|0\.)' then
    raise exception 'Private or local hosts are not accepted';
  end if;
  insert into face_index.sources(canonical_url, domain)
  values (v_url, v_host)
  on conflict (canonical_url) do update set canonical_url = excluded.canonical_url
  returning id into v_source_id;
  return v_source_id;
end;
$function$;

revoke all on function public.upsert_public_face_source(text) from public, anon, authenticated;
grant execute on function public.upsert_public_face_source(text) to service_role;

create or replace function public.list_public_face_images(p_limit integer default 50)
returns table(image_id bigint, image_url text, source_page_url text, scan_status text)
language sql
stable
set search_path = ''
as $function$
  select i.id, i.image_url, s.canonical_url, i.scan_status
  from face_index.images i
  join face_index.sources s on s.id = i.source_id
  where i.scan_status = 'queued'
  order by i.discovered_at desc
  limit greatest(1, least(p_limit, 100));
$function$;

create or replace function public.get_public_face_index_stats()
returns table(source_count bigint, image_count bigint, scanned_image_count bigint, face_vector_count bigint, queued_page_count bigint)
language sql
stable
set search_path = ''
as $function$
  select
    (select count(*) from face_index.sources),
    (select count(*) from face_index.images),
    (select count(*) from face_index.images where scan_status in ('scanned','no_face')),
    0::bigint,
    (select count(*) from face_index.crawl_jobs where status = 'queued');
$function$;

drop function if exists public.search_public_face_embeddings(text, double precision, integer);
drop function if exists public.add_public_face_embedding(bigint, text, text, text, real);
drop function if exists public.enqueue_public_face_page(text);
drop table if exists face_index.face_embeddings cascade;
