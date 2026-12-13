-- No backfill: the first event is the first real write after this migration.
CREATE TABLE crm_change_history (
 id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 actor TEXT NOT NULL,
 transaction_id BIGINT NOT NULL DEFAULT txid_current(),
 module VARCHAR(30) NOT NULL,
 record_id VARCHAR(36) NOT NULL,
 record_alias BIGINT NOT NULL,
 record_label TEXT NOT NULL,
 vehicle_id VARCHAR(36),
 previous_vehicle_id VARCHAR(36),
 action VARCHAR(12) NOT NULL,
 changes JSONB NOT NULL
);
CREATE INDEX idx_history_record ON crm_change_history(module,record_id,id DESC);
CREATE INDEX idx_history_vehicle ON crm_change_history(vehicle_id,id DESC);
CREATE INDEX idx_history_previous_vehicle ON crm_change_history(previous_vehicle_id,id DESC);
CREATE INDEX idx_history_time ON crm_change_history(occurred_at,id DESC);

-- Explicit allowlist: never copy arbitrary payloads, file contents, URLs, tokens or passwords.
CREATE FUNCTION crm_history_fields(payload JSONB) RETURNS JSONB
LANGUAGE sql IMMUTABLE SET search_path = pg_catalog AS $$
 SELECT COALESCE(jsonb_object_agg(key, value), '{}'::jsonb)
 || CASE WHEN payload ? 'image_url' THEN jsonb_build_object('photoFingerprint',md5(COALESCE(payload->>'image_url',''))) ELSE '{}'::jsonb END
 FROM jsonb_each(COALESCE(payload,'{}'::jsonb))
 WHERE key = ANY(ARRAY[
 'model','brand','year','km','color','plate','chassis','renavam','buyPrice','sellPrice',
 'purchaseDate','soldDate','saleDate','status','documentStatus','statusMc','customStatus',
 'purchaseStore','type','channel','notes','obs','description','desc','val','date','category',
 'client','clientDocument','sellerCnpj','profit','margin','name','cnpj','cpf','document',
 'phone','email','address','city','state','zip','number','neighborhood','complement',
 'fileName','fileType','storageHash','storageSize','storageMediaType','trashedAt','code','legacyValue',
 'client_document','seller_cnpj','document_status','purchase_date','buy_price','sell_price',
 'file_name','file_type','title','time','interestCarId','carId','car_id'])
 AND jsonb_typeof(value) IN ('string','number','boolean','null')
$$;

-- Runs with migration-owner privileges; runtime receives SELECT only on the history table.
CREATE FUNCTION crm_capture_change() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, public AS $$
DECLARE
 prior JSONB := '{}'::jsonb; current_data JSONB := '{}'::jsonb; delta JSONB;
 row_data public.crm_records; previous_vehicle VARCHAR(36); operation TEXT;
 numeric_alias BIGINT; who TEXT;
BEGIN
 IF TG_OP <> 'INSERT' THEN prior := public.crm_history_fields(OLD.payload); previous_vehicle := OLD.vehicle_id; END IF;
 IF TG_OP <> 'DELETE' THEN current_data := public.crm_history_fields(NEW.payload); row_data := NEW; ELSE row_data := OLD; END IF;
 SELECT COALESCE(jsonb_object_agg(k,jsonb_build_object('before',prior->k,'after',current_data->k)), '{}'::jsonb)
 INTO delta FROM (SELECT jsonb_object_keys(prior || current_data) AS k) keys
 WHERE prior->k IS DISTINCT FROM current_data->k;
 IF previous_vehicle IS DISTINCT FROM row_data.vehicle_id OR TG_OP='DELETE' AND previous_vehicle IS NOT NULL THEN
   delta := delta || jsonb_build_object('vehicleLink',jsonb_build_object('before',previous_vehicle,'after',CASE WHEN TG_OP='DELETE' THEN NULL ELSE row_data.vehicle_id END));
 END IF;
 IF TG_OP='UPDATE' AND delta='{}'::jsonb THEN RETURN NULL; END IF;
 operation := CASE WHEN TG_OP='INSERT' THEN 'create' WHEN TG_OP='DELETE' THEN 'delete'
   WHEN NOT (prior ? 'trashedAt') AND current_data ? 'trashedAt' THEN 'trash'
   WHEN prior ? 'trashedAt' AND NOT (current_data ? 'trashedAt') THEN 'restore' ELSE 'update' END;
 numeric_alias := row_data.public_id;
 IF row_data.legacy_id ~ '^[0-9]{1,13}$' AND row_data.legacy_id::bigint > 0 THEN numeric_alias := row_data.legacy_id::bigint; END IF;
 who := NULLIF(current_setting('mcampos.actor',true),'');
 INSERT INTO public.crm_change_history(actor,module,record_id,record_alias,record_label,vehicle_id,previous_vehicle_id,action,changes)
 VALUES(COALESCE(who,'Banco de dados: ' || session_user),row_data.module,row_data.id,numeric_alias,
   left(COALESCE(row_data.payload->>'model',row_data.payload->>'client',row_data.payload->>'name',row_data.payload->>'desc',row_data.payload->>'fileName',row_data.module),200),
   CASE WHEN row_data.module='estoque' THEN row_data.id ELSE row_data.vehicle_id END,previous_vehicle,operation,delta);
 RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION crm_capture_change() FROM PUBLIC;
CREATE TRIGGER crm_change_history_trigger AFTER INSERT OR UPDATE OR DELETE ON crm_records
 FOR EACH ROW EXECUTE FUNCTION crm_capture_change();
