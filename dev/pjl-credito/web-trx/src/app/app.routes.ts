import { inject } from '@angular/core';
import { Router, Routes } from '@angular/router';
import {
  LEE_CARTERA,
  LEE_CONCILIACION,
  LEE_EXPEDIENTE,
  LEE_PEDIDOS,
  LEE_RECAUDOS,
  Sesion,
  requiereRol,
  requiereSesion,
  soloRol,
} from './nucleo/api';
import { Shell } from './shell';

export const routes: Routes = [
  // Portada pública; con la sesión abierta se va directo al panel.
  {
    path: '',
    pathMatch: 'full',
    title: 'Bienvenidos a LorenteScore',
    canActivate: [() => (inject(Sesion).token() ? inject(Router).createUrlTree(['/panel']) : true)],
    loadComponent: () => import('./paginas/bienvenida').then((m) => m.Bienvenida),
  },
  {
    path: 'cargando',
    title: 'Bienvenidos a LorenteScore',
    canActivate: [requiereSesion],
    loadComponent: () => import('./paginas/carga').then((m) => m.Carga),
  },
  {
    path: 'ingreso',
    title: 'Ingreso · LorenteScore',
    loadComponent: () => import('./paginas/ingreso').then((m) => m.Ingreso),
  },
  {
    path: 'recuperar',
    title: 'Recuperar clave · LorenteScore',
    loadComponent: () => import('./paginas/recuperar').then((m) => m.Recuperar),
  },
  {
    path: 'restablecer',
    title: 'Nueva clave · LorenteScore',
    loadComponent: () => import('./paginas/restablecer').then((m) => m.Restablecer),
  },
  // Fuera del marco: con la clave vencida es la única pantalla con sesión
  {
    path: 'cambiar-clave',
    title: 'Cambiar clave · LorenteScore',
    canActivate: [
      () => (inject(Sesion).token() ? true : inject(Router).createUrlTree(['/ingreso'])),
    ],
    loadComponent: () => import('./paginas/cambiar-clave').then((m) => m.CambiarClave),
  },
  {
    path: '',
    component: Shell,
    canActivate: [requiereSesion],
    children: [
      {
        path: 'panel',
        title: 'Panel · LorenteScore',
        loadComponent: () => import('./paginas/panel').then((m) => m.Panel),
      },
      {
        path: 'solicitudes',
        title: 'Bandeja · LorenteScore',
        canActivate: [requiereRol(...LEE_EXPEDIENTE)],
        loadComponent: () => import('./paginas/bandeja').then((m) => m.Bandeja),
      },
      {
        path: 'comite',
        title: 'Comité · LorenteScore',
        canActivate: [requiereRol('COMITE', 'ANALISTA', 'RIESGO')],
        loadComponent: () => import('./paginas/bandeja').then((m) => m.Bandeja),
        data: { comite: true },
      },
      {
        path: 'solicitudes/nueva',
        title: 'Nueva solicitud · LorenteScore',
        canActivate: [soloRol('ASESOR', 'ANALISTA')],
        loadComponent: () => import('./paginas/nueva-solicitud').then((m) => m.NuevaSolicitud),
      },
      {
        path: 'solicitudes/:id',
        title: 'Expediente · LorenteScore',
        canActivate: [requiereRol(...LEE_EXPEDIENTE)],
        loadComponent: () => import('./paginas/expediente').then((m) => m.Expediente),
      },
      {
        path: 'pedidos-titular',
        title: 'Pedidos del titular · LorenteScore',
        canActivate: [soloRol('ASESOR', ...LEE_PEDIDOS)],
        loadComponent: () => import('./paginas/pedidos').then((m) => m.Pedidos),
      },
      {
        path: 'cartera',
        title: 'Cartera · LorenteScore',
        canActivate: [requiereRol(...LEE_CARTERA)],
        loadComponent: () => import('./paginas/cartera').then((m) => m.Cartera),
      },
      {
        path: 'cartera/:id',
        title: 'Crédito · LorenteScore',
        canActivate: [requiereRol(...LEE_CARTERA)],
        loadComponent: () => import('./paginas/credito').then((m) => m.Credito),
      },
      {
        path: 'recaudos',
        title: 'Recaudos · LorenteScore',
        canActivate: [soloRol(...LEE_RECAUDOS)],
        loadComponent: () => import('./paginas/recaudos').then((m) => m.Recaudos),
      },
      {
        path: 'visitas',
        title: 'Visitas de cobranza · LorenteScore',
        canActivate: [requiereRol('COBRANZA', 'CARTERA')],
        loadComponent: () => import('./paginas/visitas').then((m) => m.Visitas),
      },
      {
        path: 'provisiones',
        title: 'Provisiones · LorenteScore',
        canActivate: [requiereRol('CARTERA', 'RIESGO', 'COMITE')],
        loadComponent: () => import('./paginas/provisiones').then((m) => m.Provisiones),
      },
      {
        path: 'conciliacion',
        title: 'Conciliación · LorenteScore',
        canActivate: [soloRol(...LEE_CONCILIACION)],
        loadComponent: () => import('./paginas/conciliacion').then((m) => m.Conciliacion),
      },
      {
        path: 'tarifario',
        title: 'Tarifario · LorenteScore',
        loadComponent: () => import('./paginas/tarifario').then((m) => m.Tarifario),
      },
    ],
  },
  { path: '**', redirectTo: '' },
];
