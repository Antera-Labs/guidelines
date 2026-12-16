import type { KeyObject } from 'node:crypto';
export declare function huellaDeClave(clavePublica: KeyObject): string;
export declare function huellaDeCertificado(pem: string | Buffer): string;
export interface Servidor { huella: string; protocolo: string | null; sujeto: string; vence: string }
export declare function huellaDeServidor(host: string, puerto: number, conectar?: string, confiar?: boolean): Promise<Servidor>;
export declare function verificarFijacion(host: string, puerto: number, huellas: string[], conectar?: string, confiar?: boolean): Promise<Servidor & { aceptado: boolean }>;
