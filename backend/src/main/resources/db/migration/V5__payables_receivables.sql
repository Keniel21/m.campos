-- Empty operational ledger: no assumptions about historical payments or bank balances.
CREATE TABLE finance_settings (
 id BIGINT PRIMARY KEY CHECK(id=1),
 start_date DATE NOT NULL
);
CREATE TABLE finance_accounts (
 id UUID PRIMARY KEY,
 public_id BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE NOT NULL,
 name VARCHAR(100) NOT NULL CHECK(length(trim(name))>0),
 opening_balance NUMERIC(16,2) NOT NULL,
 active BOOLEAN NOT NULL DEFAULT true,
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE UNIQUE INDEX uq_finance_account_name ON finance_accounts(lower(trim(name)));
CREATE TABLE finance_titles (
 id UUID PRIMARY KEY,
 public_id BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE NOT NULL,
 group_id UUID NOT NULL,
 direction VARCHAR(12) NOT NULL CHECK(direction IN ('payable','receivable')),
 description VARCHAR(200) NOT NULL CHECK(length(trim(description))>0),
 counterparty VARCHAR(200) NOT NULL,
 amount NUMERIC(16,2) NOT NULL CHECK(amount>0),
 due_date DATE NOT NULL,
 installment_number INT NOT NULL CHECK(installment_number>0),
 installment_count INT NOT NULL CHECK(installment_count>=installment_number AND installment_count<=120),
 source_module VARCHAR(30),
 source_id VARCHAR(36) REFERENCES crm_records(id),
 vehicle_id VARCHAR(36) REFERENCES crm_records(id),
 cancelled_at TIMESTAMPTZ,
 cancellation_reason VARCHAR(500),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 CHECK((source_module IS NULL AND source_id IS NULL) OR (source_module IN ('estoque','vendas','despesas') AND source_id IS NOT NULL)),
 CHECK((cancelled_at IS NULL AND cancellation_reason IS NULL) OR (cancelled_at IS NOT NULL AND cancellation_reason IS NOT NULL AND length(trim(cancellation_reason))>0))
);
CREATE INDEX idx_finance_titles_due ON finance_titles(direction,due_date,id);
CREATE INDEX idx_finance_titles_source ON finance_titles(source_id);
CREATE INDEX idx_finance_titles_vehicle ON finance_titles(vehicle_id);
CREATE UNIQUE INDEX uq_finance_active_source_installment ON finance_titles(source_id,installment_number) WHERE cancelled_at IS NULL AND source_id IS NOT NULL;
CREATE TABLE finance_settlements (
 id UUID PRIMARY KEY,
 public_id BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE NOT NULL,
 title_id UUID NOT NULL REFERENCES finance_titles(id),
 account_id UUID NOT NULL REFERENCES finance_accounts(id),
 amount NUMERIC(16,2) NOT NULL CHECK(amount>0),
 paid_on DATE NOT NULL,
 method VARCHAR(100) NOT NULL CHECK(length(trim(method))>0),
 note VARCHAR(500) NOT NULL DEFAULT '',
 request_key UUID NOT NULL UNIQUE,
 reversed_at TIMESTAMPTZ,
 reversal_on DATE,
 reversal_reason VARCHAR(500),
 created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
 CHECK((reversed_at IS NULL AND reversal_on IS NULL AND reversal_reason IS NULL) OR
 (reversed_at IS NOT NULL AND reversal_on IS NOT NULL AND reversal_on>=paid_on AND reversal_reason IS NOT NULL AND length(trim(reversal_reason))>0))
);
CREATE INDEX idx_finance_settlements_title ON finance_settlements(title_id);
CREATE INDEX idx_finance_settlements_account ON finance_settlements(account_id,paid_on);

-- Preserve the original obligation and payment evidence. Corrections use cancel/reverse.
CREATE FUNCTION finance_guard_change() RETURNS trigger
LANGUAGE plpgsql SET search_path=pg_catalog,public AS $$
BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'Financial records cannot be deleted; cancel or reverse'; END IF;
 IF TG_TABLE_NAME='finance_settlements' THEN
 IF (OLD.reversed_at IS NOT NULL OR NEW.reversed_at IS NULL OR
    (to_jsonb(OLD)-ARRAY['reversed_at','reversal_on','reversal_reason']) IS DISTINCT FROM
    (to_jsonb(NEW)-ARRAY['reversed_at','reversal_on','reversal_reason'])) THEN
   RAISE EXCEPTION 'Payment can only be reversed once';
 END IF;
 END IF;
 IF TG_TABLE_NAME='finance_titles' THEN
 IF (OLD.cancelled_at IS NOT NULL OR NEW.cancelled_at IS NULL OR
    (to_jsonb(OLD)-ARRAY['cancelled_at','cancellation_reason']) IS DISTINCT FROM
    (to_jsonb(NEW)-ARRAY['cancelled_at','cancellation_reason'])) THEN
   RAISE EXCEPTION 'Title can only be cancelled once';
 END IF;
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER finance_title_guard BEFORE UPDATE OR DELETE ON finance_titles FOR EACH ROW EXECUTE FUNCTION finance_guard_change();
CREATE TRIGGER finance_settlement_guard BEFORE UPDATE OR DELETE ON finance_settlements FOR EACH ROW EXECUTE FUNCTION finance_guard_change();

CREATE FUNCTION finance_capture_change() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public AS $$
DECLARE
 prior JSONB:='{}'::jsonb; current_data JSONB; delta JSONB; k TEXT;
 car VARCHAR(36); label TEXT; operation TEXT;
BEGIN
 current_data:=to_jsonb(NEW)-ARRAY['id','public_id','created_at','request_key','group_id'];
 IF TG_OP='UPDATE' THEN prior:=to_jsonb(OLD)-ARRAY['id','public_id','created_at','request_key','group_id']; END IF;
 SELECT coalesce(jsonb_object_agg(key,jsonb_build_object('before',prior->key,'after',current_data->key)),'{}'::jsonb)
 INTO delta FROM (SELECT jsonb_object_keys(prior||current_data) AS key) keys
 WHERE prior->key IS DISTINCT FROM current_data->key;
 IF delta='{}'::jsonb THEN RETURN NULL; END IF;
 IF TG_TABLE_NAME='finance_titles' THEN car:=NEW.vehicle_id;label:=NEW.description;
 ELSIF TG_TABLE_NAME='finance_settlements' THEN SELECT vehicle_id,description INTO car,label FROM public.finance_titles WHERE id=NEW.title_id;
 ELSIF TG_TABLE_NAME='finance_accounts' THEN label:=NEW.name;
 ELSE label:='Início do controle financeiro'; END IF;
 operation:=CASE WHEN TG_OP='INSERT' THEN 'create' WHEN TG_TABLE_NAME='finance_settlements' THEN 'reverse'
  WHEN TG_TABLE_NAME='finance_titles' THEN 'cancel' ELSE 'update' END;
 INSERT INTO public.crm_change_history(actor,module,record_id,record_alias,record_label,vehicle_id,action,changes)
 VALUES(coalesce(nullif(current_setting('mcampos.actor',true),''),'Banco de dados: '||session_user),TG_TABLE_NAME,
  NEW.id::text,CASE WHEN TG_TABLE_NAME='finance_settings' THEN 1 ELSE (to_jsonb(NEW)->>'public_id')::bigint END,
  label,car,operation,delta);
 RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION finance_capture_change() FROM PUBLIC;
CREATE TRIGGER finance_settings_audit AFTER INSERT OR UPDATE ON finance_settings FOR EACH ROW EXECUTE FUNCTION finance_capture_change();
CREATE TRIGGER finance_accounts_audit AFTER INSERT OR UPDATE ON finance_accounts FOR EACH ROW EXECUTE FUNCTION finance_capture_change();
CREATE TRIGGER finance_titles_audit AFTER INSERT OR UPDATE ON finance_titles FOR EACH ROW EXECUTE FUNCTION finance_capture_change();
CREATE TRIGGER finance_settlements_audit AFTER INSERT OR UPDATE ON finance_settlements FOR EACH ROW EXECUTE FUNCTION finance_capture_change();
