"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useQueryClient } from "@tanstack/react-query";
import { useCallback, useEffect, useMemo, useRef, useState, type KeyboardEvent, type ReactNode } from "react";
import { useForm, useWatch, type Control, type FieldValues, type UseFormSetValue } from "react-hook-form";
import { applyServerErrors } from "@/components/forms/apply-server-errors";
import { Field, FormError } from "@/components/forms/field";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { api } from "@/lib/api";
import { findState, stateFromGstin, useCities, useStates } from "@/lib/places";
import { useItemUnits } from "./item-units";
import { useUnits } from "./parts";
import { CitySelect, StateSelect } from "./place-select";
import { recordSchema, toFormValues, toPayload, type FieldDef, type FieldOption } from "@/lib/record-form";
import { refreshAfterChange } from "@/lib/refresh";

interface RecordDialogProps {
  title: string;
  fields: FieldDef[];
  record?: object;
  onSubmit: (values: Record<string, unknown>) => Promise<unknown>;
  onClose: () => void;
  /** Shown under the fields, for forms that add fields of their own. */
  extra?: ReactNode;
}

const SELECT_CLASS = "h-9 w-full rounded-xl border border-input bg-white/70 px-2 text-sm";
const TEXTAREA_CLASS = "w-full rounded-xl border border-input bg-white/70 px-2 py-1.5 text-sm";

/** The unit a quantity is in, when it is not the item's own: only units that convert to it are offered. */
function ItemUnitSelect({
  field,
  units,
  control,
  setValue,
}: {
  field: FieldDef;
  units: NonNullable<FieldDef["itemUnits"]>;
  control: Control<FieldValues>;
  setValue: UseFormSetValue<FieldValues>;
}) {
  const id = `field-${field.name}`;
  const [chosen, current] = useWatch({ control, name: [units.from ?? "", field.name] });
  const picked = typeof chosen === "string" && chosen !== "" ? chosen : undefined;
  const itemId = units.itemId ?? (picked && (units.itemOf ? units.itemOf(picked) : picked));
  const { label } = useUnits();
  const { data } = useItemUnits(itemId);
  const others: FieldOption[] = itemId
    ? (data?.enterableUnitIds ?? [])
        .filter((unit) => unit !== data?.stockUnitId)
        .map((unit) => ({ value: unit, label: label(unit) }))
    : (field.options ?? []);
  const ready = data !== undefined || (!itemId && others.length > 0);
  const value = typeof current === "string" ? current : "";
  // A unit chosen for one item may not be one of another's.
  const stale = value !== "" && data !== undefined && !others.some((unit) => unit.value === value);
  useEffect(() => {
    if (stale) setValue(field.name, "");
  }, [stale, setValue, field.name]);
  return (
    <div className="space-y-1.5">
      <Label htmlFor={id}>{field.label}</Label>
      <select
        id={id}
        className={SELECT_CLASS}
        disabled={!ready}
        value={ready && !stale ? value : ""}
        onChange={(event) => setValue(field.name, event.target.value, { shouldDirty: true })}
      >
        <option value="">{data ? label(data.stockUnitId) : ready ? "Select…" : "–"}</option>
        {others.map((unit) => (
          <option key={unit.value} value={unit.value}>
            {unit.label}
          </option>
        ))}
      </select>
    </div>
  );
}

/** Adds to a list that may be empty, without leaving the form that needs it. */
function AddOption({ field, onAdded }: { field: FieldDef; onAdded: (id: string) => void }) {
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const [name, setName] = useState("");
  const [error, setError] = useState("");
  const [pending, setPending] = useState(false);
  const label = field.label.toLowerCase();

  async function add() {
    if (!name.trim()) {
      setError(`Enter a name for the ${label}`);
      return;
    }
    setError("");
    setPending(true);
    try {
      const { id } = await api.post<{ id: string }>(field.addPath as string, { name: name.trim() });
      onAdded(id);
      await refreshAfterChange(queryClient, { queryKey: [field.addPath] });
      setName("");
      setOpen(false);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "Something went wrong. Please try again.");
    } finally {
      setPending(false);
    }
  }

  // Enter belongs to this small form here, not to the record around it.
  function onKeyDown(event: KeyboardEvent) {
    if (event.key === "Enter") {
      event.preventDefault();
      add();
    }
  }

  if (!open) {
    return (
      <button type="button" className="text-sm text-primary underline underline-offset-4" onClick={() => setOpen(true)}>
        Add {label}
      </button>
    );
  }
  return (
    <div className="space-y-1">
      <div className="flex gap-2">
        <Input
          aria-label={`New ${label} name`}
          autoFocus
          maxLength={100}
          value={name}
          onChange={(event) => setName(event.target.value)}
          onKeyDown={onKeyDown}
        />
        <Button type="button" variant="outline" size="sm" disabled={pending} onClick={add}>
          {pending ? "Adding…" : "Add"}
        </Button>
        <Button type="button" variant="ghost" size="sm" disabled={pending} onClick={() => setOpen(false)}>
          Cancel
        </Button>
      </div>
      {error && <p role="alert" className="text-sm text-destructive">{error}</p>}
    </div>
  );
}

/** A dialog form for the many small records that need nothing beyond their fields. */
export function RecordDialog({ title, fields, record, onSubmit, onClose, extra }: RecordDialogProps) {
  const [formError, setFormError] = useState("");
  const added = useRef<{ field: string; id: string } | null>(null);
  const schema = useMemo(() => recordSchema(fields), [fields]);
  const {
    register,
    handleSubmit,
    setError,
    setValue,
    getValues,
    control,
    formState: { errors, isSubmitting },
  } = useForm<FieldValues>({
    resolver: zodResolver(schema as never),
    defaultValues: toFormValues(fields, record as Record<string, unknown> | undefined),
  });

  // States and cities are picked from India's list; a city the list lacks is typed under Other.
  const suggests = fields.some((field) => field.suggest);
  const states = useStates(suggests);
  const [typedState, typedGstin, typedCity] = useWatch({ control, name: ["state", "gstin", "city"] });
  const stateName = typeof typedState === "string" ? typedState : "";
  const chosenState = findState(states.data ?? [], suggests ? stateName : undefined);
  const cities = useCities(fields.some((field) => field.suggest === "city") ? chosenState?.gstCode : undefined);
  const stateNames = (states.data ?? []).map((state) => state.name);
  let stateKind: "none" | "listed" | "unlisted" = "none";
  if (chosenState) stateKind = "listed";
  else if (stateName.trim() !== "" && states.data) stateKind = "unlisted";

  /** A new state's cities are not the old one's, so the city is cleared. */
  const chooseState = useCallback(
    (name: string) => {
      if (name === getValues("state")) return;
      setValue("state", name, { shouldDirty: true });
      if (fields.some((field) => field.suggest === "city")) setValue("city", "", { shouldDirty: true });
    },
    [fields, getValues, setValue],
  );

  // A GSTIN starts with its state's code, so it fills in an empty state, or one it filled in itself. A state picked by
  // hand is kept, with a note if the GSTIN says otherwise.
  const fillsState = suggests && fields.some((field) => field.name === "gstin");
  const registered = stateFromGstin(states.data ?? [], fillsState ? typedGstin : undefined);
  const autoFilled = useRef<string | null>(null);
  useEffect(() => {
    if (!registered) return;
    const current = String(getValues("state") ?? "");
    if (current.trim() === "" || current === autoFilled.current) {
      chooseState(registered.name);
      autoFilled.current = registered.name;
    }
  }, [registered, getValues, chooseState]);
  const stateMismatch =
    registered && chosenState && registered.gstCode !== chosenState.gstCode
      ? `The GSTIN is registered in ${registered.name}.`
      : null;

  // A select cannot take a value until its option exists, which is after the refreshed list has rendered.
  useEffect(() => {
    const waiting = added.current;
    const field = fields.find(({ name }) => name === waiting?.field);
    if (waiting && field?.options?.some((option) => option.value === waiting.id)) {
      setValue(waiting.field, waiting.id);
      added.current = null;
    }
  });

  async function submit(values: FieldValues) {
    setFormError("");
    try {
      await onSubmit(toPayload(values));
      onClose();
    } catch (error) {
      setFormError(applyServerErrors(error, setError));
    }
  }

  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent className="max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{title}</DialogTitle>
        </DialogHeader>
        <form
          onSubmit={(event) => {
            // A server error from an earlier try no longer applies once the values change.
            setFormError("");
            return handleSubmit(submit)(event);
          }}
          className="space-y-4"
          noValidate
        >
          <FormError message={formError} />
          {fields.map((field) => {
            const id = `field-${field.name}`;
            const error = errors[field.name] as never;
            if (field.type === "checkbox") {
              return (
                <div key={field.name} className="flex items-center gap-2">
                  <input id={id} type="checkbox" className="size-4" {...register(field.name)} />
                  <Label htmlFor={id} className="font-normal">
                    {field.label}
                  </Label>
                </div>
              );
            }
            if (field.itemUnits) {
              return (
                <ItemUnitSelect key={field.name} field={field} units={field.itemUnits} control={control} setValue={setValue} />
              );
            }
            if (field.type === "select") {
              return (
                <div key={field.name} className="space-y-1.5">
                  <Label htmlFor={id}>{field.label}</Label>
                  <select id={id} className={SELECT_CLASS} {...register(field.name)}>
                    <option value="">Select…</option>
                    {field.options?.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}
                      </option>
                    ))}
                  </select>
                  {field.addPath && <AddOption field={field} onAdded={(id) => (added.current = { field: field.name, id })} />}
                  {errors[field.name] && (
                    <p className="text-sm text-destructive">{String(errors[field.name]?.message)}</p>
                  )}
                </div>
              );
            }
            if (field.type === "textarea") {
              return (
                <div key={field.name} className="space-y-1.5">
                  <Label htmlFor={id}>{field.label}</Label>
                  <textarea id={id} rows={3} className={TEXTAREA_CLASS} {...register(field.name)} />
                  {errors[field.name] && (
                    <p className="text-sm text-destructive">{String(errors[field.name]?.message)}</p>
                  )}
                </div>
              );
            }
            if (field.suggest === "state") {
              return (
                <StateSelect
                  key={field.name}
                  id={id}
                  label={field.label}
                  value={stateName}
                  states={stateNames}
                  note={stateMismatch}
                  error={errors[field.name] ? String(errors[field.name]?.message) : undefined}
                  onChange={(name) => {
                    autoFilled.current = null;
                    chooseState(name);
                  }}
                />
              );
            }
            if (field.suggest === "city") {
              return (
                <CitySelect
                  // Another state starts the city afresh.
                  key={`${field.name}-${chosenState?.gstCode ?? stateKind}`}
                  id={id}
                  label={field.label}
                  value={typeof typedCity === "string" ? typedCity : ""}
                  cities={cities.data}
                  state={stateKind}
                  error={errors[field.name] ? String(errors[field.name]?.message) : undefined}
                  onChange={(city) => setValue("city", city, { shouldDirty: true })}
                />
              );
            }
            return (
              <Field
                key={field.name}
                id={id}
                label={field.label}
                type={field.type === "decimal" ? "text" : (field.type ?? "text")}
                inputMode={field.type === "decimal" ? "decimal" : undefined}
                error={error}
                {...register(field.name)}
              />
            );
          })}
          {extra}
          <Button type="submit" disabled={isSubmitting}>
            Save
          </Button>
        </form>
      </DialogContent>
    </Dialog>
  );
}
