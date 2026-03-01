# 🎵 Spotistats

Aplicación web Spring Boot que conecta con la API de Spotify para mostrar estadísticas del perfil musical del usuario y genera un análisis personalizado usando la IA de Google Gemini.

## ✨ Funcionalidades

- Autenticación OAuth2 con Spotify
- Visualización de artistas y canciones más escuchadas
- Gráficas de estadísticas musicales
- Análisis de personalidad musical generado por Google Gemini (con caché de 30 minutos)

## 🛠️ Tecnologías

- Java 17 + Spring Boot 3
- Spring Security OAuth2
- Google Gemini API (`gemini-2.5-flash`)
- Spotify Web API
- Thymeleaf + HTML/CSS/JS

## 🚀 Cómo ejecutar el proyecto

### 1. Clonar el repositorio

```bash
git clone https://github.com/TU_USUARIO/spotistats.git
cd spotistats
```

### 2. Configurar credenciales

Copia el archivo de ejemplo y rellena tus credenciales reales:

```bash
cp src/main/resources/application.yml.example src/main/resources/application.yml
```

Edita `src/main/resources/application.yml` y sustituye:

| Placeholder | Dónde obtenerlo |
|---|---|
| `YOUR_SPOTIFY_CLIENT_ID` | [Spotify Developer Dashboard](https://developer.spotify.com/dashboard) |
| `YOUR_SPOTIFY_CLIENT_SECRET` | [Spotify Developer Dashboard](https://developer.spotify.com/dashboard) |
| `YOUR_GEMINI_API_KEY` | [Google AI Studio](https://aistudio.google.com/app/apikey) |

> ⚠️ En el Dashboard de Spotify, añade `http://127.0.0.1:8081/login/oauth2/code/spotify` como **Redirect URI**.

### 3. Ejecutar

```bash
./mvnw spring-boot:run
```

### 4. Subir a GitHub

Asegúrate de que el archivo `.gitignore` está configurado correctamente para evitar subir credenciales sensibles. El archivo ya incluye exclusiones para `application.yml` y otros archivos sensibles.

## 📁 Estructura del proyecto

```
src/
├── main/
│   ├── java/com/spotify/demo/
│   │   ├── SpotistatsApplication.java   # Punto de entrada
│   │   ├── SpotifyController.java       # Controlador principal
│   │   ├── GeminiService.java           # Integración con Gemini AI
│   │   └── SecurityConfig.java         # Configuración OAuth2
│   └── resources/
│       ├── application.yml.example      # Plantilla de configuración
│       └── templates/
│           └── dashboard.html           # Vista principal
```

## 🔑 Notas sobre la API de Gemini

- El modelo usado es `gemini-2.5-flash` (compatible con cuentas nuevas).
- Los análisis se cachean 30 minutos por usuario para evitar superar el límite de peticiones.
- Si ves el error `429 TOO_MANY_REQUESTS`, espera unos minutos o usa una API key con cuota disponible.
