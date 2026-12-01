import { HttpClient, HttpErrorResponse, HttpEvent } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { API_URL } from '../../auth.service';

/*
 * Contratos do perfil do restaurante — espelham os DTOs do backend
 * (branch feat/restaurant-profile-api: RestaurantProfileResponse, UpdateRestaurantProfileRequest,
 * BusinessHours*, RestaurantMediaResponse). O backend é a autoridade das regras.
 */

export type PublicationStatus = 'DRAFT' | 'PUBLISHED' | 'SUSPENDED';

export interface RestaurantProfile {
  id: string;
  name: string;
  slug: string;
  description: string | null;
  /** Campo interno do backend (restaurante ativo na plataforma). Não é o status de publicação. */
  active: boolean;
  phone: string | null;
  whatsapp: string | null;
  instagram: string | null;
  website: string | null;
  address: string | null;
  latitude: number | null;
  longitude: number | null;
  category: string | null;
  publicationStatus: PublicationStatus;
}

/**
 * PATCH /restaurants/{id}: campo omitido = mantém o valor; string vazia = limpa o campo.
 * Latitude/longitude omitidas mantêm os valores atuais; removeCoordinates=true limpa ambas explicitamente.
 */
export interface UpdateRestaurantProfile {
  name?: string;
  description?: string;
  slug?: string;
  phone?: string;
  whatsapp?: string;
  instagram?: string;
  website?: string;
  address?: string;
  latitude?: number;
  longitude?: number;
  category?: string;
  /** Remove latitude e longitude já salvas; não pode ser combinado com novas coordenadas. */
  removeCoordinates?: boolean;
}

export type DayOfWeek = 'MONDAY' | 'TUESDAY' | 'WEDNESDAY' | 'THURSDAY' | 'FRIDAY' | 'SATURDAY' | 'SUNDAY';

export interface BusinessInterval { opensAt: string; closesAt: string; }
export interface BusinessDay { dayOfWeek: DayOfWeek; intervals: BusinessInterval[]; }

export type MediaType = 'LOGO' | 'COVER' | 'PHOTO';

export interface RestaurantAuditEvent {
  id: string;
  actorUserId: string;
  actorName: string;
  actorRole: 'OWNER' | 'MANAGER' | 'STAFF' | 'UNKNOWN';
  eventType: string;
  summary: string;
  subjectId: string | null;
  createdAt: string;
}

export interface RestaurantAuditPage {
  content: RestaurantAuditEvent[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  hasNext: boolean;
  hasPrevious: boolean;
}

export interface RestaurantMedia {
  id: string;
  type: MediaType;
  /** URL pública da imagem no provedor (ImageKit). */
  url: string;
  contentType: string;
  sizeBytes: number;
  width: number;
  height: number;
  createdAt: string;
}

/** Limites documentados pela API de mídia (validados de novo no servidor). */
export const MEDIA_LIMITS = {
  LOGO: 5 * 1024 * 1024,
  COVER: 10 * 1024 * 1024,
  PHOTO: 10 * 1024 * 1024,
  maxPhotos: 100,
  types: ['image/jpeg', 'image/png', 'image/webp'],
  extensions: ['jpg', 'jpeg', 'png', 'webp']
};

export const PUBLICATION_LABEL: Record<PublicationStatus, string> = {
  DRAFT: 'Rascunho',
  PUBLISHED: 'Publicado',
  SUSPENDED: 'Suspenso'
};

@Injectable({ providedIn: 'root' })
export class RestaurantProfileService {
  private readonly http = inject(HttpClient);
  private base(restaurantId: string): string {
    return `${API_URL}/api/v1/restaurants/${restaurantId}`;
  }

  getProfile(restaurantId: string): Observable<RestaurantProfile> {
    return this.http.get<RestaurantProfile>(this.base(restaurantId));
  }

  updateProfile(restaurantId: string, changes: UpdateRestaurantProfile): Observable<RestaurantProfile> {
    return this.http.patch<RestaurantProfile>(this.base(restaurantId), changes);
  }

  getBusinessHours(restaurantId: string): Observable<BusinessDay[]> {
    return this.http.get<BusinessDay[]>(`${this.base(restaurantId)}/business-hours`);
  }

  /** Substitui a grade semanal inteira; dias omitidos ficam fechados. */
  replaceBusinessHours(restaurantId: string, days: BusinessDay[]): Observable<BusinessDay[]> {
    return this.http.put<BusinessDay[]>(`${this.base(restaurantId)}/business-hours`, { days });
  }

  getAudit(restaurantId: string, page = 0, size = 20): Observable<RestaurantAuditPage> {
    return this.http.get<RestaurantAuditPage>(`${this.base(restaurantId)}/audit`, {
      params: { page, size }
    });
  }

  listMedia(restaurantId: string): Observable<RestaurantMedia[]> {
    return this.http.get<RestaurantMedia[]>(`${this.base(restaurantId)}/media`);
  }

  /** Upload multipart (type + file), com eventos de progresso. */
  uploadMedia(restaurantId: string, type: MediaType, file: File): Observable<HttpEvent<RestaurantMedia>> {
    const form = new FormData();
    form.append('type', type);
    form.append('file', file, file.name);
    return this.http.post<RestaurantMedia>(`${this.base(restaurantId)}/media`, form, { reportProgress: true, observe: 'events' });
  }

  deleteMedia(restaurantId: string, mediaId: string): Observable<void> {
    return this.http.delete<void>(`${this.base(restaurantId)}/media/${mediaId}`);
  }

  /** POST /restaurants/{id}/publish — OWNER e MANAGER (PR #22). Restaurante suspenso: 409. */
  publish(restaurantId: string): Observable<RestaurantProfile> {
    return this.http.post<RestaurantProfile>(`${this.base(restaurantId)}/publish`, null);
  }

  /** POST /restaurants/{id}/unpublish — volta para DRAFT sem apagar conteúdo. */
  unpublish(restaurantId: string): Observable<RestaurantProfile> {
    return this.http.post<RestaurantProfile>(`${this.base(restaurantId)}/unpublish`, null);
  }

  /**
   * GET /restaurants/{id}/qrcode — PNG gerado pelo backend apontando para a URL pública
   * configurada em PUBLIC_RESTAURANT_URL_PREFIX. O frontend não gera QR Code próprio.
   */
  downloadQrCode(restaurantId: string): Observable<Blob> {
    return this.http.get(`${this.base(restaurantId)}/qrcode`, { responseType: 'blob' });
  }
}

/** Mensagens por status HTTP e contexto, aproveitando a mensagem segura do ApiExceptionHandler quando presente. */
export function profileErrorMessage(error: unknown, context: 'profile' | 'hours' | 'media-upload' | 'media-delete' | 'load'): string {
  const status = error instanceof HttpErrorResponse ? error.status : -1;
  const apiMessage = error instanceof HttpErrorResponse && typeof error.error?.message === 'string' && error.error.message.trim()
    ? error.error.message.trim()
    : null;
  if (status === 0) return 'Não foi possível conectar ao Boraê. Verifique sua conexão e tente novamente.';
  if (status === 401) return 'Sua sessão expirou. Entre novamente para continuar.';
  if (status === 403) return 'Seu papel neste restaurante não permite administrar o perfil. Somente proprietário e gerentes podem editar.';
  if (status === 404) return context === 'media-delete' ? 'Esta imagem já não existe.' : 'Restaurante não encontrado ou inativo.';
  if (status === 429) return apiMessage ?? 'Muitas solicitações em sequência. Aguarde alguns instantes e tente novamente.';
  if (status >= 500) return context === 'media-upload'
    ? 'O servidor não conseguiu armazenar a imagem agora. Tente novamente em instantes.'
    : 'O servidor encontrou um problema. Tente novamente em instantes.';
  switch (context) {
    case 'profile':
      if (status === 409) return 'Este endereço público já está em uso por outro restaurante.';
      if (status === 400) return apiMessage ?? 'Confira os campos: nome obrigatório, endereço público só com letras, números e hífens, e latitude/longitude informadas juntas e dentro dos limites.';
      break;
    case 'hours':
      if (status === 400) return 'A grade não foi aceita. Confira se cada dia aberto tem horários completos, se o fechamento é depois da abertura e se os intervalos não se sobrepõem.';
      break;
    case 'media-upload':
      if (status === 413) return 'Arquivo grande demais. A logo pode ter até 5 MB; a capa e cada foto, até 10 MB.';
      if (status === 409) return 'O restaurante já atingiu o limite de 100 fotos.';
      if (status === 400) return 'Não foi possível processar a imagem. Envie um arquivo JPEG, PNG ou WebP válido.';
      break;
  }
  return 'Não foi possível concluir a operação. Tente novamente.';
}
