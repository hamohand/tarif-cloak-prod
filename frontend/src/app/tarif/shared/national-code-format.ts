/**
 * Formate un code tarifaire selon la notation officielle :
 * - P10 DZ (10 chiffres) : 1206001000 -> 1206.00.10.00
 * - NC8 UE (8 chiffres)  : 12060010   -> 1206.00.10
 * - SH6 (6 chiffres)     : 120600     -> 1206.00
 * Les autres longueurs (position 4, chapitre) sont retournées sans modification.
 */
export function formatOfficialCode(code: string | null | undefined): string {
  if (!code) {
    return '';
  }
  const digits = code.replace(/[^0-9]/g, '');
  if (digits.length === 10) {
    return `${digits.slice(0, 4)}.${digits.slice(4, 6)}.${digits.slice(6, 8)}.${digits.slice(8, 10)}`;
  }
  if (digits.length === 8) {
    return `${digits.slice(0, 4)}.${digits.slice(4, 6)}.${digits.slice(6, 8)}`;
  }
  if (digits.length === 6) {
    return `${digits.slice(0, 4)}.${digits.slice(4, 6)}`;
  }
  return digits || code;
}
