# ADR 0005 — Design de tokens e gestão de chaves RS256

- **Status:** aceita

## Decisão

- **Token de acesso:** JWT assinado em **RS256** (Nimbus). Chaves públicas servidas em `/.well-known/jwks.json` (via gateway: `/api/auth/.well-known/jwks.json`) com `kid`.
- **Refresh token:** valor aleatório opaco; apenas o hash SHA-256 é salvo no banco (padrão 7 dias). Cada uso rotaciona o token dentro da mesma *família*. Reapresentar um token já consumido revoga imediatamente toda a família e retorna `401` (`noRollbackFor`). Logout também revoga a família.
- **Senhas:** BCrypt (força 12). Tokens de redefinição têm uso único, hash persistido e expiração.
- **Ordem de resolução da chave de assinatura:**
  1. `OLYMPUS_JWT_PRIVATE_KEY` (PKCS#8 PEM — recomendada em produção/ambientes compartilhados).
  2. Chave ativa na tabela `signing_key` (gerada automaticamente no primeiro boot de dev).
- **Segredos em repouso:** senhas SMTP de tenants usam AES-256-GCM com `OLYMPUS_ENCRYPTION_KEY`.
- **Guarda de startup:** com perfil `prod`, `auth-service` recusa iniciar se senha root, chave de criptografia, chave interna ou senha do banco estiverem ausentes ou com valores padrão de desenvolvimento.

## Procedimento de rotação de chave JWT

1. Gere um novo par RSA (`openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 ...`) e atualize `OLYMPUS_JWT_PRIVATE_KEY`.
2. Faça rollout do `auth-service`: novos tokens sairão com o novo `kid` e os verificadores buscarão o JWKS atualizado automaticamente.
3. Clientes com tokens antigos recebem `401` uma vez e renovam silenciosamente usando o refresh token opaco.

## Consequências

- Serviços e módulos dependem apenas da URL pública interna do JWKS e dispensam IdP externo (Keycloak etc.).
